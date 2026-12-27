// swift-tools-version:5.9
// Only for testing the logic without Xcode: `cd ios && swift test`. The app itself is ApniGallery.xcodeproj.
import PackageDescription

let package = Package(
    name: "Core",
    targets: [
        .target(name: "Core", path: "ApniGallery/Core"),
        .testTarget(name: "CoreTests", dependencies: ["Core"], path: "CoreTests"),
    ]
)
