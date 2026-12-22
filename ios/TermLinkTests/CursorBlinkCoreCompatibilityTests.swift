// SPDX-License-Identifier: GPL-3.0-only
// Verify cursor blinking modes through the packaged core and application bridge.
import XCTest
@testable import TermLink

final class CursorBlinkCoreCompatibilityTests: XCTestCase {
    private func makeTerminal() throws -> TLTerminalBridge {
        XCTAssertTrue(TLTerminalBridge.available)
        return try XCTUnwrap(TLTerminalBridge(columns: 80, rows: 24, sequence: 63))
    }
    private func output(_ bytes: Data, at sequence: UInt64, to core: TLTerminalBridge) throws {
        try core.applyData(bytes, kind: 1, sequence: sequence, columns: 0, rows: 0)
    }
    private func check(_ core: TLTerminalBridge, blinking: UInt8, nextSequence: UInt64) throws -> TerminalFrame {
        let bytes = try XCTUnwrap(core.renderFrame())
        let decoded = try TerminalFrame.decode(bytes)
        XCTAssertEqual(bytes[68], 1, "Mode 12 must retain the underline cursor chosen by DECSCUSR")
        XCTAssertEqual(bytes[69], blinking)
        XCTAssertEqual(decoded.nextSequence, nextSequence)
        return decoded
    }
    func testMode12OffOnSnapshotRestoreAndFollowingOutputThroughAppBridge() throws {
        let core = try makeTerminal()
        try output(Data("\u{1b}[3 q\u{1b}[?12lAFTER-BLINK-OFF\r\n".utf8), at: 63, to: core)
        _ = try check(core, blinking: 0, nextSequence: 64)
        let snapshot = try XCTUnwrap(core.exportSnapshot()), restored = try makeTerminal()
        try restored.importSnapshot(snapshot)
        _ = try check(restored, blinking: 0, nextSequence: 64)
        try output(Data("\u{1b}[?12hAFTER-BLINK-ON\r\n".utf8), at: 64, to: restored)
        _ = try check(restored, blinking: 1, nextSequence: 65)
        try output(Data("OUTPUT-CONTINUES 中文".utf8), at: 65, to: restored)
        let frame = try check(restored, blinking: 1, nextSequence: 66)
        let text = frame.cells.map(\.text).joined()
        XCTAssertTrue(text.contains("AFTER-BLINK-OFF"))
        XCTAssertTrue(text.contains("AFTER-BLINK-ON"))
        XCTAssertTrue(text.contains("OUTPUT-CONTINUES 中文"))
        XCTAssertEqual(try restored.encodeKey(1, scalar: 99, modifiers: 4, paste: nil), Data([3]))
    }
    func testMode12SplitOutputKeepsAppFrameAndSequenceContract() throws {
        for (sequence, expected): (String, UInt8) in [("\u{1b}[?12l", 0), ("\u{1b}[?12h", 1)] {
            let bytes = Data(sequence.utf8)
            for split in 1..<bytes.count {
                let core = try makeTerminal()
                try output(Data("\u{1b}[3 q".utf8), at: 63, to: core)
                try output(bytes.prefix(split), at: 64, to: core)
                try output(bytes.suffix(bytes.count - split), at: 65, to: core)
                try output(Data("AFTER-SPLIT".utf8), at: 66, to: core)
                let frame = try check(core, blinking: expected, nextSequence: 67)
                XCTAssertTrue(frame.cells.map(\.text).joined().contains("AFTER-SPLIT"))
            }
        }
    }
}
