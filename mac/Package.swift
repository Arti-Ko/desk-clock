// swift-tools-version: 6.0
import PackageDescription

let package = Package(
    name: "DeskClock",
    platforms: [.macOS("26.0")],
    targets: [
        .executableTarget(
            name: "DeskClock",
            swiftSettings: [.swiftLanguageMode(.v5)]
        ),
        .testTarget(
            name: "DeskClockTests",
            dependencies: ["DeskClock"],
            swiftSettings: [.swiftLanguageMode(.v5)]
        ),
    ]
)
