// SPDX-License-Identifier: GPL-3.0-only
import Foundation

/// Recipient-local, escaped evidence. Never include this text in errors or telemetry.
struct TerminalProtocolDiagnostic: Equatable, Sendable {
    let text: String
    let category: String
    let reason: String
    let sequence: String

    private init(text: String, category: String, reason: String, sequence: String) {
        self.text = text; self.category = category; self.reason = reason; self.sequence = sequence
    }
    static func parse(_ text: String) -> Self? {
        guard text.utf8.count <= 4096, text.hasSuffix("\n"),
              text.utf8.allSatisfy({ $0 == 10 || (32...126).contains($0) }),
              text.hasPrefix("TL-DIAG/1\n") || text.hasPrefix("TL-DIAG/2\n") else { return nil }
        let lines = text.dropLast().split(separator: "\n", omittingEmptySubsequences: false)
        var fields: [String: String] = [:]
        for line in lines.dropFirst() {
            guard let split = line.firstIndex(of: "="), split != line.startIndex else { return nil }
            let key = String(line[..<split])
            guard fields.updateValue(String(line[line.index(after: split)...]), forKey: key) == nil else { return nil }
        }
        let base: Set<String> = ["category", "reason", "family", "sequence", "hex", "start", "end", "observed_bytes", "hidden_bytes", "truncated_bytes"]
        let extended: Set<String> = ["detected_at", "last_byte", "last_codepoint", "core_revision", "source_dirty", "output_profile", "width_profile", "direction", "core_impact", "rejected_parameter_index", "rejected_parameter"]
        let version2 = lines.first == "TL-DIAG/2"
        guard Set(fields.keys) == (version2 ? base.union(extended) : base) else { return nil }
        func value(_ key: String) -> String { fields[key]! }
        guard ["unsupported", "malformed", "limit_exceeded"].contains(value("category")),
              ["CSI", "OSC", "DCS", "APC", "ESC", "C0", "C1", "TEXT"].contains(value("family")),
              !value("reason").trimmingCharacters(in: .whitespaces).isEmpty, value("reason").count <= 256 else { return nil }
        let hex = value("hex").split(separator: " ", omittingEmptySubsequences: false)
        guard (1...192).contains(hex.count), hex.allSatisfy({ $0.count == 2 && $0.utf8.allSatisfy(isHex) }) else { return nil }
        let bytes = hex.map { UInt8($0, radix: 16)! }
        let escaped = bytes.map { byte -> String in
            switch byte {
            case 27: return "<ESC>"
            case 92: return "\\\\"
            case 32...126: return String(UnicodeScalar(byte))
            default: return String(format: "\\x%02X", byte)
            }
        }.joined()
        guard value("sequence") == escaped,
              let start = position(value("start")), let end = position(value("end")),
              let observed = decimal(value("observed_bytes")), let hidden = decimal(value("hidden_bytes")),
              let truncated = decimal(value("truncated_bytes")), hidden <= observed, truncated <= observed - hidden,
              observed - hidden - truncated == UInt64(bytes.count), end.sequence >= start.sequence,
              end.sequence != start.sequence || (end.offset > start.offset && end.offset - start.offset == observed) else { return nil }
        if version2 {
            guard let detection = position(value("detected_at")), detection.sequence == end.sequence,
                  detection.offset + 1 == end.offset,
                  value("core_revision") == "unavailable" || (value("core_revision").count == 40 && value("core_revision").utf8.allSatisfy({ isHex($0) || (97...102).contains($0) })),
                  ["true", "false", "unknown"].contains(value("source_dirty")),
                  ["0", "1"].contains(value("output_profile")), ["1", "2"].contains(value("width_profile")),
                  value("direction") == "output", ["failed_closed", "operation_rejected"].contains(value("core_impact")) else { return nil }
            let index = value("rejected_parameter_index"), parameter = value("rejected_parameter")
            if index == "unavailable" {
                guard parameter == "unavailable" else { return nil }
            } else {
                guard let number = decimal(index), number <= 31, String(number) == index else { return nil }
                let header = bytes.filter { ($0 >= 32 && $0 != 127) || $0 == 27 }
                let prefix: Int
                if header.starts(with: [27, 91]) || header.starts(with: [27, 80]) { prefix = 2 }
                else if header.first == 155 || header.first == 144 { prefix = 1 }
                else { return nil }
                var body = header.dropFirst(prefix)
                if let first = body.first, (60...63).contains(first) { body = body.dropFirst() }
                let numeric = String(decoding: body.prefix { (48...57).contains($0) || $0 == 59 || $0 == 58 }, as: UTF8.self)
                let parameters = numeric.split(omittingEmptySubsequences: false, whereSeparator: { $0 == ";" || $0 == ":" })
                guard number < UInt64(parameters.count), parameter == (parameters[Int(number)].isEmpty ? "<default>" : String(parameters[Int(number)])) else { return nil }
            }
            if hidden > 0 {
                guard value("last_byte") == "redacted", value("last_codepoint") == "redacted" else { return nil }
            } else {
                let last = value("last_byte")
                guard last.count == 2, last.utf8.allSatisfy(isHex), truncated != 0 || last == hex.last.map(String.init) else { return nil }
                let expected: String
                if truncated != 0 { expected = "unavailable" }
                else if let decoded = String(bytes: bytes, encoding: .utf8), let scalar = decoded.unicodeScalars.last { expected = String(format: "U+%04X", scalar.value) }
                else { expected = "invalid_or_incomplete_utf8" }
                guard value("last_codepoint") == expected else { return nil }
            }
        }
        return .init(text: text, category: value("category"), reason: value("reason"), sequence: escaped)
    }
    private static func isHex(_ byte: UInt8) -> Bool { (48...57).contains(byte) || (65...70).contains(byte) }
    private static func decimal(_ text: String) -> UInt64? {
        guard !text.isEmpty, text.utf8.allSatisfy({ (48...57).contains($0) }) else { return nil }
        return UInt64(text)
    }
    private static func position(_ text: String) -> (sequence: UInt64, offset: UInt64)? {
        let parts = text.split(separator: ":", omittingEmptySubsequences: false)
        guard parts.count == 2, let sequence = decimal(String(parts[0])), let offset = decimal(String(parts[1])), offset <= UInt32.max else { return nil }
        return (sequence, offset)
    }
}

struct TerminalSessionEnd: Equatable, Sendable {
    let lifecycle: String?
    let exitCode: Int32?
    let diagnostic: TerminalProtocolDiagnostic?
    let diagnosticNotice: String?
    var status: String {
        if lifecycle == "INTERRUPTED" { return "会话已中断" }
        return exitCode.map { "已结束 · 退出码 \($0)" } ?? "已结束"
    }
    init(_ event: RelayClient.Opened) {
        let payload = event.payload
        let states = payload.values(3)
        let state = states.count == 1 && states[0].wire == 2 ? String(data: states[0].data, encoding: .utf8) : nil
        lifecycle = event.type == .interrupted ? "INTERRUPTED" : ["EXITED", "INTERRUPTED", "ENDED"].contains(state ?? "") ? state : nil
        let exits = payload.values(8)
        if exits.count == 1, exits[0].wire == 0,
           exits[0].integer <= UInt64(Int32.max) || exits[0].integer >= UInt64(bitPattern: Int64(Int32.min)) {
            exitCode = Int32(truncatingIfNeeded: exits[0].integer)
        } else { exitCode = nil }
        let evidence = payload.values(10)
        guard !evidence.isEmpty else { diagnostic = nil; diagnosticNotice = nil; return }
        guard event.type == .ended, event.recipientSealed,
              evidence.count == 1, evidence[0].wire == 2 else {
            diagnostic = nil; diagnosticNotice = "主机诊断未通过校验，未展示内容。"; return
        }
        if evidence[0].data.starts(with: Data("TL-DIAG/3\n".utf8)) {
            diagnostic = nil; diagnosticNotice = "主机诊断版本 TL-DIAG/3 尚未支持，未展示内容。"; return
        }
        guard evidence[0].data.count <= 4096, let text = String(data: evidence[0].data, encoding: .utf8) else {
            diagnostic = nil; diagnosticNotice = "主机诊断未通过校验，未展示内容。"; return
        }
        diagnostic = TerminalProtocolDiagnostic.parse(text)
        diagnosticNotice = diagnostic == nil ? "主机诊断未通过校验，未展示内容。" : nil
    }
}
