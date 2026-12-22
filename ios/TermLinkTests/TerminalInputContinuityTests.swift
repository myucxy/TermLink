// SPDX-License-Identifier: GPL-3.0-only
import XCTest
@testable import TermLink

final class TerminalInputContinuityTests: XCTestCase {
    @MainActor func testReopeningAndRestartingPreserveSequenceWithinLiveLease() throws {
        let state = SecureState(scope: "input-sequence-test-" + UUID().uuidString)
        let device = UUID()
        var sequence = TerminalInputSequence()
        let first = try sequence.next(state: state, device: device)
        XCTAssertGreaterThan(first, 65_536) // Migration from the volatile counter.
        var previous = first
        for _ in 1...4096 {
            let next = try sequence.next(state: state, device: device)
            XCTAssertGreaterThan(next, previous)
            previous = next
        }
        var restarted = TerminalInputSequence()
        XCTAssertGreaterThan(try restarted.next(state: state, device: device), previous)
        let exhaustedDevice = UUID()
        try state.save(UInt64(Int64.max), name: "terminal-input-sequence:" + exhaustedDevice.uuidString)
        var exhausted = TerminalInputSequence()
        XCTAssertThrowsError(try exhausted.next(state: state, device: exhaustedDevice))
    }

    func testFullBracketedPasteAndLegacyMacLimit() throws {
        let terminal = try XCTUnwrap(TLTerminalBridge(columns: 40, rows: 6, sequence: 1))
        try terminal.applyData(Data("\u{1b}[?2004h".utf8), kind: 1, sequence: 1, columns: 0, rows: 0)
        let text = Data(repeating: 97, count: 65_536)
        let encoded = try XCTUnwrap(terminal.encodeKey(0, scalar: 0, modifiers: 0, paste: text))
        XCTAssertEqual(encoded, Data("\u{1b}[200~".utf8) + text + Data("\u{1b}[201~".utf8))
        XCTAssertNoThrow(try TerminalInputSize.validate(encoded, platform: "macos", extended: true))
        XCTAssertNoThrow(try TerminalInputSize.validate(encoded, platform: "windows", extended: false))
        XCTAssertThrowsError(try TerminalInputSize.validate(encoded, platform: "macos", extended: false))
        XCTAssertNoThrow(try TerminalInputSize.validate(Data(repeating: 97, count: 16_384), platform: "macos", extended: false))
        XCTAssertThrowsError(try TerminalInputSize.validate(encoded + Data([97]), platform: "macos", extended: true))
        // Key encoding can expand the source text. Windows retains its own transport limits.
        XCTAssertNoThrow(try TerminalInputSize.validate(encoded + Data([97]), platform: "windows", extended: false))
    }
}
