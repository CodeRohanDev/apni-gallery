# Apni Gallery

A private photo and video gallery for one family, on a server you own. The phone's own photos and the family's photos stay in separate tabs, and no photo leaves the phone until someone sends it or turns on auto-send for a folder.

- **Family:** albums, likes, text and voice comments, birthdays, a family tree you can print, sending to chosen people only
- **Phone:** a full gallery with search by people and pets, a map, a photo editor, collages, videos and a photo book
- **Private:** faces are recognised on the phone, never on the server. Files are in your own private Cloudflare R2 bucket
- **English and Hindi**, light and dark

<p>
  <img src="docs/screenshots/family.webp" width="32%" alt="The family tab with everyone's photos">
  <img src="docs/screenshots/albums.webp" width="32%" alt="Family albums">
  <img src="docs/screenshots/comments.webp" width="32%" alt="Likes and comments on a photo">
  <img src="docs/screenshots/tree.webp" width="32%" alt="Printable family tree">
  <img src="docs/screenshots/more.webp" width="32%" alt="People, pets, collages, birthdays and map">
  <img src="docs/screenshots/hindi.webp" width="32%" alt="The same app in Hindi and light colours">
</p>

The family and photos shown are made up.

Whoever runs the server can open the photos stored on it. They are not end-to-end encrypted.

| Folder | What it is | State |
|---|---|---|
| `android/` | Kotlin, Jetpack Compose, Android 11+ | In daily use |
| `ios/` | Swift, SwiftUI, iOS 18+ | New, not yet compiled in Xcode |
| `server/` | Cloudflare Worker, D1 and R2 | In daily use |

**To run it for your own family, follow [docs/self-host.md](docs/self-host.md).** A small family fits in Cloudflare's free plan (10 GB of photos).

## Everyday commands

In `server/`:

- `npm run deploy`: put the server live
- `npm run admin-code`: a code for the first sign-in, or for the admin's new phone
- `node upload-link.mjs --remote ["Member name"]`: a private web link for sending photos from an iPhone or computer. It can only send, works for 30 days, and a new one stops that person's old one.
- `npm run backup`: copy every family photo to this computer (`~/Pictures/Apni Gallery backup`, one folder for each album). It fetches only what is new and never deletes. Another folder: `npm run backup -- /path`.
- Test: `npx wrangler d1 migrations apply apni-gallery --local && npx wrangler dev`, then `npm test` in a second terminal. `npm run test:families` needs nothing running.
- Many families on one server: set the variable `GOOGLE_CLIENT_ID`. Then people sign in with Google, start a family or join one with a code, and each family sees only its own (`family_id` in every table). Without it the server is for one family and needs no Google account. The apps do not have this sign-in yet.

In `android/`: `./gradlew assembleRelease` (raise `versionCode` for each update). Back up `release.jks` and `keystore.properties`: without them the installed app cannot be updated.

## Good to know
- Family news on Android comes through Firebase push, if you set it up. Google only gets "something is new"; the phone fetches the rest from our server. The key is the Worker secret `FCM_KEY`: `cd server && npx wrangler secret put FCM_KEY < service-account.json`.
- Private photos live only inside the app. Uninstalling it deletes them.
- Every way of sending (Android, iPhone, web link) takes the location out of a photo or video first. The map uses OpenStreetMap tiles and needs no key.
- `cd server && npm test` signs in again as the local admin, so a phone joined to the local server is signed out. The live server is not touched.
- Every morning at 8 (India) the server checks birthdays and anniversaries and empties old trash (`crons` in `server/wrangler.jsonc`, in UTC).
- Faces are found on each phone, never on the server. Models are in `android/app/src/main/assets/faces/`: `find.onnx` (YuNet) and `know.onnx` (SFace), both from OpenCV Zoo. How alike two faces must be is `SAME` in `Faces.kt`: raise it if different people get mixed, lower it if one person is split.
- Pictures of members are in R2 at `face/<member id>` and everyone in the family can see them.
- The three tunes in `assets/tunes/` were made for this app, so they are free to use.
- Pets (dogs and cats) use three more models in `assets/faces/`, loaded only once someone adds a pet: `maybe.onnx` and `pets.onnx` (YOLOX nano and tiny, Apache 2.0) find animals, `which.onnx` (open-noodle/pet-recognition-small, Apache 2.0, made smaller with onnxruntime `quantize_dynamic`, MatMul and Gemm to QUInt8) tells them apart. `SAME_PET` in `Faces.kt` works like `SAME`.
- The family tree (`tree` table, `server/src/tree.ts`, `Tree.kt`; `Poster.kt` places everyone and draws the same poster for the screen, the PDF and the picture; `Vine.kt` is the second design, hanging from the top) is shared by the whole family. New people are only ever added next to someone, so the tree can't loop. One partner each.
- Month videos are chosen, drawn and saved on the phone. On the 1st the daily cron only rings the phones, so this stays on the free Workers plan.
- The photo book writes its own small PDF (`PictureBook` in `Book.kt`): one JPEG per A4 page at 250 dpi.
- TV uses Android's own casting: a mirrored TV shows the full-screen slideshow, and a TV that gets its own screen is drawn on directly.

## iPhone app (`ios/`)

Swift and SwiftUI, iOS 18 or newer, no packages. Written on Linux: only the logic and the tree drawing have been compiled so far, the rest has only had a syntax check. Expect a few compiler errors the first time.

1. Copy `ios/Server.example.swift` to `ios/ApniGallery/Server.swift` and put your server's address in it. On a Mac with Xcode 16 or newer open `ios/ApniGallery.xcodeproj`.
2. Target ApniGallery, Signing & Capabilities: choose your Team (a free Apple ID works). If the identifier is taken, change `com.apnigallery.app` to something of your own.
3. Connect the iPhone, turn on Developer Mode (Settings, Privacy & Security), choose it on top and press Run. The first time also trust the developer in Settings, General, VPN & Device Management.
4. Join with a code for a **new member**. "New phone" for an existing member signs their Android phone out.

With a free Apple ID the app stops opening after 7 days; press Run again. Nothing is lost.

Not on iPhone yet: people and pets, collages and videos, photo editor, month videos, photo book, TV screen, widget, share sheet entry. Different from Android because of iOS: no Trash in the Phone tab (Apple keeps Recently Deleted to itself), sending goes on only while the app is open and about half a minute after, and family news arrives when iOS lets the app look (instant push needs the paid developer account).

Tests for the logic, also on Linux: `cd ios && swift test`.

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md). Pull requests need the [contributor agreement](CLA.md).

## License

[GNU AGPL v3](LICENSE), copyright 2026 CodeRohanDev. You may use, change and share it. If you run a changed version for other people, you must offer them its source code. The license covers the code, not the name "Apni Gallery" or its icon: give your own published version another name and icon. Fonts, models and libraries by others keep their own licenses: [THIRD_PARTY.md](THIRD_PARTY.md).
