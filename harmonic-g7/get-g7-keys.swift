// Harmonic: writes the G7 sign-on keys to harmonic-g7/g7-keys.txt, which Git ignores and the
// next build packages. See docs/g7-direct.md, "Getting the G7 keys". The format is xDrip+'s key
// QR (xDrip+ utils/QRcodeUtils.java and utils/DisplayQRCode.java, commit 0c90cd2, GPLv3).
//
// Run once on a Mac, from the repository root:
//   swift harmonic-g7/get-g7-keys.swift              downloads the key QR xDrip's guide shows
//   swift harmonic-g7/get-g7-keys.swift QR_IMAGE     reads a QR image saved by hand instead
//
// It decodes the QR with CoreImage, checks the text is xDrip's xdp2 form holding b__keks_p1,
// b__keks_p2 and b__keks_p3, each over 100 bytes, and only then writes the text. It prints
// lengths, entry names, the file's SHA-256 and its path; never the text or a value. On any
// failed check it writes nothing and exits non-zero with the reason.
import CoreImage
import CryptoKit
import Foundation

let qrURL = URL(string: "https://navid200.github.io/xDrip/docs/Dexcom/images/G7_keks_QR.png")!
let output = URL(fileURLWithPath: #filePath).deletingLastPathComponent().appendingPathComponent("g7-keys.txt")
let wanted = ["b__keks_p1", "b__keks_p2", "b__keks_p3"]

func fail(_ message: String) -> Never {
    FileHandle.standardError.write((message + "\n").data(using: .utf8)!)
    exit(1)
}

let args = CommandLine.arguments
guard args.count <= 2 else { fail("usage: swift harmonic-g7/get-g7-keys.swift [QR_IMAGE]") }

let imageData: Data
if args.count == 2 {
    guard let d = FileManager.default.contents(atPath: args[1]) else { fail("cannot read \(args[1])") }
    imageData = d
} else {
    guard let d = try? Data(contentsOf: qrURL) else { fail("could not download \(qrURL)") }
    imageData = d
}

guard let image = CIImage(data: imageData),
      let detector = CIDetector(ofType: CIDetectorTypeQRCode, context: nil, options: nil),
      let text = detector.features(in: image).compactMap({ ($0 as? CIQRCodeFeature)?.messageString }).first
else { fail("no QR code found in the image") }

guard text.hasPrefix("xdp2:") else { fail("the QR text is not xDrip's xdp2 form") }
var b64 = String(text.dropFirst(5))
while b64.count % 4 != 0 { b64 += "=" }
guard let gz = Data(base64Encoded: b64) else { fail("the QR text is not Base64") }

// gunzip reads the payload from a pipe, so nothing decoded is ever written to disk before the checks pass.
let gunzip = Process()
gunzip.executableURL = URL(fileURLWithPath: "/usr/bin/gunzip")
gunzip.arguments = ["-c"]
let input = Pipe()
let pipe = Pipe()
gunzip.standardInput = input
gunzip.standardOutput = pipe
gunzip.standardError = FileHandle.nullDevice
guard (try? gunzip.run()) != nil else { fail("cannot run /usr/bin/gunzip") }
let feeder = Thread {
    input.fileHandleForWriting.write(gz)
    try? input.fileHandleForWriting.close()
}
feeder.start()
let raw = pipe.fileHandleForReading.readDataToEndOfFile()
gunzip.waitUntilExit()
guard gunzip.terminationStatus == 0 else { fail("the QR payload is not gzip") }

// A big-endian 16-bit count, then per entry: 16-bit key length, UTF-8 key, 16-bit value length, value.
var at = 0
func short() -> Int {
    guard at + 2 <= raw.count else { fail("the QR payload is truncated") }
    let v = Int(raw[raw.startIndex + at]) << 8 | Int(raw[raw.startIndex + at + 1])
    at += 2
    return v
}
func skip(_ n: Int) -> Data {
    guard at + n <= raw.count else { fail("the QR payload is truncated") }
    let d = raw.subdata(in: (raw.startIndex + at)..<(raw.startIndex + at + n))
    at += n
    return d
}
var lengths: [String: Int] = [:]
var others: [String] = []
for _ in 0..<short() {
    let key = String(decoding: skip(short()), as: UTF8.self)
    let len = short()
    _ = skip(len)
    if wanted.contains(key) { lengths[key] = len } else { others.append(key) }
}
for k in wanted {
    guard let n = lengths[k] else { fail("\(k) is missing") }
    guard n > 100 else { fail("\(k) is \(n) bytes, not over 100") }
}

let file = Data((text + "\n").utf8)
guard (try? file.write(to: output, options: .atomic)) != nil else { fail("cannot write \(output.path)") }
let hash = SHA256.hash(data: file).map { String(format: "%02x", $0) }.joined()
print("keks_p1 \(lengths["b__keks_p1"]!) bytes, keks_p2 \(lengths["b__keks_p2"]!) bytes, keks_p3 \(lengths["b__keks_p3"]!) bytes")
if !others.isEmpty { print("other entries: \(others.sorted().joined(separator: ", "))") }
print("sha256 of the file: \(hash)")
print("wrote \(output.path)")
