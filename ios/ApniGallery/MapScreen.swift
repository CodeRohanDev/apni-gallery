import CoreLocation
import MapKit
import SwiftUI

/// Where this phone's photos were taken. Read on the phone; place names are asked from Apple once for each ~10 km square and remembered.
actor Places {
    struct Spot: Hashable { let id: String, lat: Double, lon: Double; var name: String? }
    static let shared = Places()
    private var names: [String: String] = UserDefaults.standard.dictionary(forKey: "places") as? [String: String] ?? [:]
    private func cell(_ s: Spot) -> String { "\((s.lat * 10).rounded() / 10),\((s.lon * 10).rounded() / 10),\(prefs.hindi ? "hi" : "en")" }

    func known(_ items: [Item]) -> [String: Spot] {
        var out: [String: Spot] = [:]
        for a in Local.assets(items) { if let c = a.location?.coordinate, CLLocationCoordinate2DIsValid(c), c.latitude != 0 || c.longitude != 0 { var s = Spot(id: a.localIdentifier, lat: c.latitude, lon: c.longitude); s.name = names[cell(s)]; out[s.id] = s } }
        return out
    }
    func name(_ spots: [Spot]) async {
        var todo: [String: Spot] = [:]
        for s in spots where names[cell(s)] == nil { todo[cell(s)] = s }
        for (c, s) in todo.prefix(40) { // Apple allows about one a second
            guard !Task.isCancelled, let p = try? await CLGeocoder().reverseGeocodeLocation(CLLocation(latitude: s.lat, longitude: s.lon), preferredLocale: prefs.locale).first else { break } // offline: try next time
            var parts: [String] = []
            for w in [p.locality, p.subAdministrativeArea, p.administrativeArea, p.country] { if let w, !parts.contains(w) { parts.append(w) } }
            names[c] = parts.joined(separator: ", ")
            try? await Task.sleep(for: .seconds(1.2))
        }
        UserDefaults.standard.set(names, forKey: "places")
    }
}

struct MapScreen: View {
    @Environment(Store.self) private var store
    @Environment(\.look) private var look
    @State private var spots: [String: Places.Spot]?
    @State private var near: [Item]?
    @State private var none: Set<String> = []
    var body: some View {
        PageBox(back: { if near != nil { withAnimation { near = nil } } else { store.go(.none) } }) {
            VStack(spacing: 0) {
                if let near {
                    MediaGrid(items: near, selected: $none, selectable: false, open: { i, at in store.open(near, i, at, .phone) }) {
                        Header(title: spots?[near[0].id]?.name?.split(separator: ",").first.map(String.init) ?? tr("This place", "यह जगह"), subtitle: counts(near), onBack: { withAnimation { self.near = nil } })
                    }
                } else {
                    Header(title: tr("Map", "नक़्शा"), subtitle: spots.map { tr("\($0.count) photos with a place", "\($0.count) फ़ोटो की जगह पता है") }, onBack: { store.go(.none) })
                    if !Local.allowed { Empty(title: tr("See where photos were taken", "देखें फ़ोटो कहाँ खींची गई"), text: tr("Allow photos in the Phone tab first. Places are never sent to your family.", "पहले फ़ोन टैब में फ़ोटो की इजाज़त दें। जगह परिवार को कभी नहीं जाती।"), start: 2) }
                    else if let spots {
                        if spots.isEmpty { Empty(title: tr("No places found", "कोई जगह नहीं मिली"), text: tr("Turn on location for the Camera in your phone's settings. New photos will then show up here.", "फ़ोन की सेटिंग में कैमरे की लोकेशन चालू करें। फिर नई फ़ोटो यहाँ दिखेंगी।"), start: 2) }
                        else { PhotoMap(spots: Array(spots.values)) { ids in let all = Set(ids); withAnimation { near = (store.local ?? []).filter { all.contains($0.id) }.nonEmpty } }.clipShape(RoundedRectangle(cornerRadius: 28)).padding(.horizontal, 12).padding(.bottom, 12) }
                    } else { ProgressView().controlSize(.large).frame(maxHeight: .infinity) }
                }
            }
        }
        .task(id: store.local?.count ?? -1) {
            guard let local = store.local else { return }
            let s = await Places.shared.known(local); spots = s
            await Places.shared.name(Array(s.values)); spots = await Places.shared.known(local)
        }
    }
}
extension Array { var nonEmpty: Self? { isEmpty ? nil : self } }

/// Apple's own map, because it can gather thousands of photos into groups.
private struct PhotoMap: UIViewRepresentable {
    let spots: [Places.Spot]
    let open: ([String]) -> Void
    final class Pin: NSObject, MKAnnotation { let id: String; let coordinate: CLLocationCoordinate2D; init(_ s: Places.Spot) { id = s.id; coordinate = CLLocationCoordinate2D(latitude: s.lat, longitude: s.lon) } }

    func makeCoordinator() -> Guide { Guide(open) }
    func makeUIView(context: Context) -> MKMapView {
        let m = MKMapView(); m.delegate = context.coordinator; m.showsCompass = false; m.isPitchEnabled = false
        m.register(PinView.self, forAnnotationViewWithReuseIdentifier: MKMapViewDefaultAnnotationViewReuseIdentifier)
        m.register(PinView.self, forAnnotationViewWithReuseIdentifier: MKMapViewDefaultClusterAnnotationViewReuseIdentifier)
        return m
    }
    func updateUIView(_ m: MKMapView, context: Context) {
        context.coordinator.open = open
        let ids = Set(spots.map(\.id))
        guard ids != context.coordinator.shown else { return }
        let first = context.coordinator.shown.isEmpty
        context.coordinator.shown = ids
        m.removeAnnotations(m.annotations); let pins = spots.map(Pin.init); m.addAnnotations(pins)
        if first { m.showAnnotations(pins, animated: false) }
    }
    final class Guide: NSObject, MKMapViewDelegate {
        var open: ([String]) -> Void
        var shown: Set<String> = []
        init(_ o: @escaping ([String]) -> Void) { open = o }
        func mapView(_ m: MKMapView, didSelect a: MKAnnotation) {
            m.deselectAnnotation(a, animated: false)
            if let p = a as? Pin { open([p.id]); return }
            guard let c = a as? MKClusterAnnotation else { return }
            let pins = c.memberAnnotations.compactMap { $0 as? Pin }
            // A group far apart opens up on the map; one place opens its photos
            let far = pins.map { MKMapPoint($0.coordinate).distance(to: MKMapPoint(c.coordinate)) }.max() ?? 0
            if far > 400, pins.count > 3 { m.showAnnotations(pins, animated: true) } else { open(pins.map(\.id)) }
        }
    }
    private final class PinView: MKAnnotationView {
        private let picture = UIImageView(), number = UILabel()
        private var job: Task<Void, Never>?
        override init(annotation: MKAnnotation?, reuseIdentifier: String?) {
            super.init(annotation: annotation, reuseIdentifier: reuseIdentifier)
            frame = CGRect(x: 0, y: 0, width: 58, height: 58); clusteringIdentifier = "photo"; collisionMode = .rectangle
            picture.frame = bounds; picture.contentMode = .scaleAspectFill; picture.clipsToBounds = true; picture.layer.cornerRadius = 17; picture.layer.borderWidth = 3; picture.layer.borderColor = UIColor.white.cgColor; picture.backgroundColor = UIColor(0x2D46F5)
            number.font = typeface(12, 700, hindi: false); number.textColor = UIColor(0x11153B); number.backgroundColor = UIColor(0xFFB31F); number.textAlignment = .center; number.layer.cornerRadius = 11; number.clipsToBounds = true
            layer.shadowColor = UIColor(0x11153B).cgColor; layer.shadowOpacity = 0.3; layer.shadowRadius = 5; layer.shadowOffset = CGSize(width: 0, height: 3)
            addSubview(picture); addSubview(number)
        }
        required init?(coder: NSCoder) { nil }
        override var annotation: MKAnnotation? { didSet { if annotation is Pin { clusteringIdentifier = "photo" } } }
        override func prepareForDisplay() {
            super.prepareForDisplay()
            let group = annotation as? MKClusterAnnotation, pin = annotation as? Pin ?? group?.memberAnnotations.first as? Pin
            let n = group?.memberAnnotations.count ?? 1
            number.isHidden = n == 1; number.text = n.formatted()
            let w = max(22, number.intrinsicContentSize.width + 12); number.frame = CGRect(x: bounds.maxX - w + 7, y: -7, width: w, height: 22)
            isAccessibilityElement = true; accessibilityLabel = tr("\(n) photos here", "यहाँ \(n) फ़ोटो")
            picture.image = nil; job?.cancel()
            if let id = pin?.id, let a = Local.asset(id) { job = Task { [weak self] in for await i in Images.shared.thumb(Local.item(a), points: 90) { self?.picture.image = i } } }
        }
    }
}
