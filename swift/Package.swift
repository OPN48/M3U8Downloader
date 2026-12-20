// swift-tools-version: 5.9
// SPDX-License-Identifier: LicenseRef-MITNC-1.0
import PackageDescription

let package = Package(
    name: "m3u8download",
    platforms: [
        .macOS(.v12)
    ],
    products: [
        .executable(name: "m3u8download", targets: ["m3u8download"]),
        .library(name: "M3U8Core", targets: ["M3U8Core"])
    ],
    targets: [
        .target(
            name: "M3U8Core",
            linkerSettings: [
                .linkedFramework("Foundation")
            ]
        ),
        .executableTarget(
            name: "m3u8download",
            dependencies: ["M3U8Core"]
        ),
        .testTarget(
            name: "M3U8CoreTests",
            dependencies: ["M3U8Core"]
        )
    ]
)
