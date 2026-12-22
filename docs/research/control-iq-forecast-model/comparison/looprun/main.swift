// Runs Loop's algorithm, unchanged, over one input per line; writes one compact answer per line.
import Foundation
import LoopAlgorithm
let dec = JSONDecoder(); dec.dateDecodingStrategy = .iso8601
let lines = try! String(contentsOfFile: CommandLine.arguments[1], encoding: .utf8).split(separator: "\n")
var out = [String](repeating: "", count: lines.count)
let lock = NSLock()
DispatchQueue.concurrentPerform(iterations: lines.count) { i in
    var o: [String: Any] = [:]
    do {
        var input = try dec.decode(AlgorithmInputFixture.self, from: Data(lines[i].utf8))
        o["t"] = Int(input.predictionStart.timeIntervalSince1970)
        input.recommendationType = .automaticBolus
        let a = Algorithm.run(input: input)
        let enc = JSONEncoder(); enc.dateEncodingStrategy = .secondsSince1970
        let full = try JSONSerialization.jsonObject(with: enc.encode(a)) as! [String: Any]
        o["pred"] = full["predictedGlucose"]
        o["iob"] = a.activeInsulin; o["cob"] = a.activeCarbs
        switch a.recommendationResult {
        case .success(let r): o["auto"] = r.automatic?.bolusUnits ?? 0
        case .failure(let e): o["error"] = String(describing: e)
        }
        input.recommendationType = .manualBolus
        if case .success(let r) = Algorithm.run(input: input).recommendationResult { o["manual"] = r.manual?.amount ?? 0 }
    } catch { o["error"] = "input: \(error)" }
    let s = String(data: try! JSONSerialization.data(withJSONObject: o.compactMapValues { $0 }), encoding: .utf8)!
    lock.lock(); out[i] = s; lock.unlock()
}
FileManager.default.createFile(atPath: CommandLine.arguments[2], contents: Data(out.joined(separator: "\n").utf8))
