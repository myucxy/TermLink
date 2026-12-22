// SPDX-License-Identifier: GPL-3.0-only
import Foundation

/// Shared by all terminal views on one account Relay. The host requires increasing,
/// not contiguous, input sequences. Reserve before use so a crash only skips numbers.
@MainActor struct TerminalInputSequence {
    private var last: UInt64 = 0
    private var reserved: UInt64 = 0

    mutating func next(state: SecureState, device: UUID) throws -> UInt64 {
        if last == reserved {
            let key = "terminal-input-sequence:" + device.uuidString
            let previous = try state.load(key, as: UInt64.self) ?? 0
            // A first run after upgrading can rejoin a lease used by the old, volatile counter.
            let clockFloor = UInt64(max(0, Date().timeIntervalSince1970 * 1000)) * 1024
            let start = max(previous, clockFloor)
            guard start <= UInt64(Int64.max) - 4096 else { throw ClientError.limitExceeded }
            try state.save(start + 4096, name: key)
            reserved = start + 4096
            last = start
        }
        last += 1
        return last
    }
}

enum TerminalInputSize {
    static let maximumSourceBytes = 64 * 1024
    static let extendedCapability = Data("terminal_input_64k_v1".utf8)

    static func validate(_ data: Data, platform: String, extended: Bool) throws {
        // A bracketed paste adds ESC[200~ and ESC[201~ around the encoded content.
        guard !data.isEmpty else { throw ClientError.limitExceeded }
        guard platform == "macos" else { return }
        guard data.count <= maximumSourceBytes + 12 else { throw ClientError.limitExceeded }
        if !extended, data.count > 16 * 1024 {
            throw ClientError.unavailable("此 Mac 客户端单次接收上限为 16 KiB。请更新电脑端，或缩短本次输入。")
        }
    }
}
