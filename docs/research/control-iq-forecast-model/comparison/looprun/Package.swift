// swift-tools-version: 6.0
import PackageDescription
let package = Package(name: "looprun", platforms: [.macOS(.v13)],
  dependencies: [.package(path: "../loop-src/LoopAlgorithm")],
  targets: [.executableTarget(name: "looprun", dependencies: [.product(name: "LoopAlgorithm", package: "LoopAlgorithm")])],
  swiftLanguageModes: [.v5])
