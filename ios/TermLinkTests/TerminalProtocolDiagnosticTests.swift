// SPDX-License-Identifier: GPL-3.0-only
import XCTest
import CryptoKit
import SwiftUI
@testable import TermLink

final class TerminalProtocolDiagnosticTests: XCTestCase {
    static let legacy = """
    TL-DIAG/1
    category=unsupported
    reason=private mode
    family=CSI
    sequence=<ESC>[?1034h
    hex=1B 5B 3F 31 30 33 34 68
    start=1:2
    end=2:5
    observed_bytes=8
    hidden_bytes=0
    truncated_bytes=0

    """
    static let extended = legacy.replacingOccurrences(of: "TL-DIAG/1", with: "TL-DIAG/2") + """
    detected_at=2:4
    last_byte=68
    last_codepoint=U+0068
    core_revision=ef177a8d38ee3fe0b6747e75636a169de061038a
    source_dirty=false
    output_profile=0
    width_profile=1
    direction=output
    core_impact=failed_closed
    rejected_parameter_index=0
    rejected_parameter=1034

    """
    func testCompleteV1AndV2RetainExactEscapedEvidence() throws {
        for text in [Self.legacy, Self.extended] {
            let result = try XCTUnwrap(TerminalProtocolDiagnostic.parse(text))
            XCTAssertEqual(result.category, "unsupported")
            XCTAssertEqual(result.reason, "private mode")
            XCTAssertEqual(result.sequence, "<ESC>[?1034h")
            XCTAssertEqual(result.text, text)
        }
    }
    func testRejectsDuplicateMissingUnknownAndControlFields() {
        for text in [Self.legacy + "reason=private mode\n",
                     Self.legacy.replacingOccurrences(of: "family=CSI\n", with: ""),
                     Self.legacy + "extra=1\n", Self.legacy + "\n", String(Self.legacy.dropLast()),
                     Self.legacy.replacingOccurrences(of: "private mode", with: "private\rmode"),
                     Self.legacy.replacingOccurrences(of: "private mode", with: "private\u{0}mode"),
                     Self.legacy.replacingOccurrences(of: "private mode", with: "模式"),
                     Self.legacy.replacingOccurrences(of: "private mode", with: "   "),
                     Self.legacy.replacingOccurrences(of: "private mode", with: String(repeating: "x", count: 257)),
                     Self.legacy + String(repeating: "x", count: 4096)] {
            XCTAssertNil(TerminalProtocolDiagnostic.parse(text))
        }
    }
    func testHexAndEscapedSequenceMustDescribeIdenticalBytes() {
        for text in [Self.legacy.replacingOccurrences(of: "<ESC>", with: "\\x1B"),
                     Self.legacy.replacingOccurrences(of: "1B", with: "1b"),
                     Self.legacy.replacingOccurrences(of: "hex=1B ", with: "hex=1B  "),
                     Self.legacy.replacingOccurrences(of: "hex=1B", with: "hex=GG"),
                     Self.legacy.replacingOccurrences(of: "?1034h", with: "?9999h")] {
            XCTAssertNil(TerminalProtocolDiagnostic.parse(text))
        }
        let escaped = Self.legacy.replacingOccurrences(of: "<ESC>[?1034h", with: "\\\\\\x00A")
            .replacingOccurrences(of: "1B 5B 3F 31 30 33 34 68", with: "5C 00 41")
            .replacingOccurrences(of: "observed_bytes=8", with: "observed_bytes=3")
        XCTAssertNotNil(TerminalProtocolDiagnostic.parse(escaped))
    }
    func testCoordinatesAndCountsRejectOverflowAndImpossibleRanges() {
        let invalid = ["start=1:2": ["start=3:2", "start=2:5", "start=2:0", "start=-1:2", "start=1:4294967296", "start=18446744073709551616:2"],
                       "observed_bytes=8": ["observed_bytes=7", "observed_bytes=+8", "observed_bytes=18446744073709551616"],
                       "hidden_bytes=0": ["hidden_bytes=9"], "truncated_bytes=0": ["truncated_bytes=9"]]
        for (field, replacements) in invalid {
            for replacement in replacements { XCTAssertNil(TerminalProtocolDiagnostic.parse(Self.legacy.replacingOccurrences(of: field, with: replacement))) }
        }
        XCTAssertNotNil(TerminalProtocolDiagnostic.parse(Self.legacy.replacingOccurrences(of: "start=1:2", with: "start=2:0").replacingOccurrences(of: "end=2:5", with: "end=2:8")))
        XCTAssertNil(TerminalProtocolDiagnostic.parse(Self.extended.replacingOccurrences(of: "detected_at=2:4", with: "detected_at=2:4294967295")))
    }
    func testV2RequiresAllMetadataAndCorrectLastByteCodepointAndParameter() {
        let invalid = ["detected_at=2:4": "detected_at=1:4", "core_revision=ef177a8d38ee3fe0b6747e75636a169de061038a": "core_revision=dirty",
                       "source_dirty=false": "source_dirty=maybe", "output_profile=0": "output_profile=2", "width_profile=1": "width_profile=0",
                       "direction=output": "direction=input", "core_impact=failed_closed": "core_impact=ok", "last_byte=68": "last_byte=69",
                       "last_codepoint=U+0068": "last_codepoint=U+0069", "rejected_parameter_index=0": "rejected_parameter_index=00",
                       "rejected_parameter=1034": "rejected_parameter=9999"]
        for (field, replacement) in invalid { XCTAssertNil(TerminalProtocolDiagnostic.parse(Self.extended.replacingOccurrences(of: field, with: replacement))) }
        XCTAssertNil(TerminalProtocolDiagnostic.parse(Self.extended.replacingOccurrences(of: "last_byte=68\n", with: "")))
        XCTAssertNil(TerminalProtocolDiagnostic.parse(Self.extended.replacingOccurrences(of: "rejected_parameter_index=0", with: "rejected_parameter_index=32")))
    }
    func testV2RedactionAndTruncationRemainExplicit() {
        let hidden = Self.extended.replacingOccurrences(of: "hidden_bytes=0", with: "hidden_bytes=2")
            .replacingOccurrences(of: "observed_bytes=8", with: "observed_bytes=10")
            .replacingOccurrences(of: "last_byte=68", with: "last_byte=redacted").replacingOccurrences(of: "last_codepoint=U+0068", with: "last_codepoint=redacted")
        XCTAssertNotNil(TerminalProtocolDiagnostic.parse(hidden))
        XCTAssertNil(TerminalProtocolDiagnostic.parse(hidden.replacingOccurrences(of: "last_byte=redacted", with: "last_byte=68")))
        let truncated = Self.extended.replacingOccurrences(of: "observed_bytes=8", with: "observed_bytes=9")
            .replacingOccurrences(of: "truncated_bytes=0", with: "truncated_bytes=1").replacingOccurrences(of: "last_codepoint=U+0068", with: "last_codepoint=unavailable")
        XCTAssertNotNil(TerminalProtocolDiagnostic.parse(truncated))
        XCTAssertNil(TerminalProtocolDiagnostic.parse(truncated.replacingOccurrences(of: "last_codepoint=unavailable", with: "last_codepoint=U+0068")))
    }
    func testUnknownVersionsDoNotBecomeValidatedDiagnostics() {
        for version in ["0", "3", "4"] { XCTAssertNil(TerminalProtocolDiagnostic.parse(Self.extended.replacingOccurrences(of: "TL-DIAG/2", with: "TL-DIAG/" + version))) }
        let result = TerminalSessionEnd(event(diagnostic: Self.extended.replacingOccurrences(of: "TL-DIAG/2", with: "TL-DIAG/3")))
        XCTAssertNil(result.diagnostic)
        XCTAssertEqual(result.diagnosticNotice, "主机诊断版本 TL-DIAG/3 尚未支持，未展示内容。")
        XCTAssertEqual(result.lifecycle, "INTERRUPTED")
    }
    func testMissingExitIsNotSuccessOrSynthetic125AndExplicitZeroIsPreserved() throws {
        let interrupted = TerminalSessionEnd(event(diagnostic: Self.extended))
        XCTAssertEqual(interrupted.lifecycle, "INTERRUPTED"); XCTAssertNil(interrupted.exitCode)
        XCTAssertEqual(interrupted.status, "会话已中断")
        var payload = ProtoMessage(); payload.set(3, "EXITED")
        payload = try ProtoMessage(payload.encoded() + Data([0x40, 0])) // optional int32 field 8, present zero.
        let exited = TerminalSessionEnd(event(payload: payload))
        XCTAssertEqual(exited.exitCode, 0); XCTAssertEqual(exited.status, "已结束 · 退出码 0"); XCTAssertNil(exited.diagnostic)
        var negative = ProtoMessage(); negative.set(3, "EXITED"); negative.set(8, UInt64(bitPattern: -1))
        XCTAssertEqual(TerminalSessionEnd(event(payload: negative)).exitCode, -1)
        var invalid = payload; invalid.set(8, UInt64.max / 2)
        XCTAssertNil(TerminalSessionEnd(event(payload: invalid)).exitCode)
    }
    func testMalformedDuplicateWrongWireAndUnsealedEvidenceCannotBecomeVisible() {
        var invalidUTF8 = ProtoMessage(); invalidUTF8.set(3, "INTERRUPTED"); invalidUTF8.set(10, Data([0xff]))
        var duplicate = event(diagnostic: Self.extended).payload; duplicate.add(10, Data(Self.extended.utf8))
        var wrongWire = ProtoMessage(); wrongWire.set(3, "INTERRUPTED"); wrongWire.set(10, UInt64(10))
        for sample in [event(payload: invalidUTF8), event(payload: duplicate), event(payload: wrongWire), event(diagnostic: Self.extended, sealed: false), event(diagnostic: Self.extended, type: .upsert)] {
            let result = TerminalSessionEnd(sample)
            XCTAssertNil(result.diagnostic); XCTAssertNotNil(result.diagnosticNotice)
            XCTAssertEqual(result.lifecycle, "INTERRUPTED"); XCTAssertNil(result.exitCode)
        }
    }
    func testEndedEventKeepsNativeFrameAndAdvancesSnapshotWithoutInventingOutput() throws {
        let core = try XCTUnwrap(TLTerminalBridge(columns:40,rows:6,sequence:1))
        try core.applyData(Data("last committed frame".utf8),kind:1,sequence:1,columns:0,rows:0)
        let before = try TerminalFrame.decode(core.renderFrame())
        let end = TerminalSessionEnd(event(diagnostic: Self.extended))
        XCTAssertNotNil(end.diagnostic); XCTAssertNil(end.exitCode)
        try core.applyData(Data(),kind:3,sequence:2,columns:0,rows:0)
        let restored = try XCTUnwrap(TLTerminalBridge(columns:40,rows:6,sequence:1))
        try restored.importSnapshot(XCTUnwrap(core.exportSnapshot()))
        let after = try TerminalFrame.decode(restored.renderFrame())
        XCTAssertEqual(after.nextSequence, 3)
        XCTAssertEqual(after.cells.map(\.text), before.cells.map(\.text))
    }
    private func event(diagnostic: String? = nil, sealed: Bool = true, type: WireType = .ended, payload: ProtoMessage? = nil) -> RelayClient.Opened {
        var body = payload ?? ProtoMessage()
        if payload == nil { body.set(3, "INTERRUPTED"); if let diagnostic { body.set(10, diagnostic) } }
        return .init(route: UUID(), type: type, sequence: 2, payload: body, generation: UUID(), recipientSealed: sealed)
    }
}

@MainActor final class TerminalHostEndIntegrationTests: XCTestCase {
    @MainActor private struct Fixture {
        let mobile = DeviceIdentity(), host = DeviceIdentity(), sessionID = UUID()
        let relay: RelayClient, pc: PC, api: APIClient
        init() throws {
            let scope = "terminal-diagnostic-fixture-" + UUID().uuidString
            api = APIClient(root:URL(string:"https://terminal-diagnostic-fixture.invalid")!, identity:mobile, tokens:try TokenStore(scope:scope))
            relay = RelayClient(api:api,identity:mobile)
            pc = try PC(.object(["id":.string(UUID().uuidString),"device_id":.string(host.id.uuidString),"key_epoch":.number(1)]))
            try relay.bind(pc:pc, device:DeviceRecord(.object(["id":.string(host.id.uuidString),"trust_state":.string("TRUSTED"),"exchange_public_key":.string(try host.publicExchange.base64URL),"key_epoch":.number(1)])))
        }
        func envelope(recipient: UUID?, type: WireType = .ended) throws -> ProtoMessage {
            var body = ProtoMessage(); body.set(3,"INTERRUPTED"); body.set(10,TerminalProtocolDiagnosticTests.extended)
            var wire = ProtoMessage(); wire.set(1,UInt64(1)); wire.set(2,type.rawValue); wire.set(3,sessionID.bytes); wire.set(4,host.id.bytes)
            wire.set(5,UInt64(1)); wire.set(6,UInt64(2)); wire.set(9,Data("epoch-00000001".utf8)); wire.set(10,Data(repeating:1,count:12))
            if let recipient { wire.set(12,recipient.bytes) }
            let pair = try SessionCrypto.pairwise(identity:mobile,peer:host.publicExchange,pc:host.id,mobile:mobile.id,epoch:1)
            let key = SessionCrypto.session(pair,id:sessionID,direction:1,keyID:wire.bytes(9))
            wire.set(11,try SessionCrypto.seal(body.encoded(),key:key,nonce:wire.bytes(10),aad:wire.encoded()))
            return wire
        }
        func controller(state: SecureState = SecureState(scope:"unused-diagnostic-fixture")) -> TerminalController {
            TerminalController(session:.init(id:sessionID,pcID:pc.id,title:"fixture",shell:"sh",lifecycle:"RUNNING",columns:40,rows:6,lastSequence:0),pc:pc,relay:relay,api:api,identity:mobile,state:state)
        }
    }
    func testRealRecipientEnvelopeDecodesDiagnosticAndStopsControllerWithoutGenericError() async throws {
        let fixture = try Fixture(), controller = fixture.controller()
        try fixture.relay.bindSession(fixture.sessionID,pcID:fixture.pc.id) { event in controller.recordSessionEnd(event) }
        try await fixture.relay.receive(.data(try fixture.envelope(recipient:fixture.mobile.id).encoded()),owner:UUID())
        XCTAssertEqual(controller.protocolDiagnostic?.sequence,"<ESC>[?1034h")
        XCTAssertEqual(controller.protocolDiagnostic?.reason,"private mode")
        XCTAssertEqual(controller.status,"会话已中断"); XCTAssertNil(controller.hostEnd?.exitCode)
        XCTAssertFalse(controller.canInput); XCTAssertNil(controller.error)
        controller.requestAutomaticControl()
        do { try await controller.requestControl(); XCTFail("Ended session reacquired input") } catch { }
        XCTAssertFalse(controller.canInput)
    }
    func testBroadcastEndStillFencesLifecycleButDoesNotValidateDiagnostic() async throws {
        let fixture = try Fixture(), controller = fixture.controller()
        try fixture.relay.bindSession(fixture.sessionID,pcID:fixture.pc.id) { event in controller.recordSessionEnd(event) }
        try await fixture.relay.receive(.data(try fixture.envelope(recipient:nil).encoded()),owner:UUID())
        XCTAssertEqual(controller.status,"会话已中断"); XCTAssertNil(controller.protocolDiagnostic)
        XCTAssertNotNil(controller.hostEnd?.diagnosticNotice); XCTAssertFalse(controller.canInput)
    }
    func testWrongRecipientAndTamperedCiphertextNeverReachDiagnosticConsumer() async throws {
        let fixture = try Fixture()
        var deliveries = 0
        try fixture.relay.bindSession(fixture.sessionID,pcID:fixture.pc.id) { _ in deliveries += 1 }
        do { try await fixture.relay.receive(.data(try fixture.envelope(recipient:UUID()).encoded()),owner:UUID()); XCTFail("Wrong recipient accepted") } catch { }
        var wire = try fixture.envelope(recipient:fixture.mobile.id), cipher = wire.bytes(11)
        cipher[cipher.startIndex] ^= 1; wire.set(11,cipher)
        do { try await fixture.relay.receive(.data(wire.encoded()),owner:UUID()); XCTFail("Corrupt ciphertext accepted") } catch { }
        XCTAssertEqual(deliveries,0)
    }
    func testMalformedOrUnknownDiagnosticStillEndsController() throws {
        for text in ["private unescaped\u{1b}[?1034h",TerminalProtocolDiagnosticTests.extended.replacingOccurrences(of:"TL-DIAG/2",with:"TL-DIAG/3")] {
            let fixture = try Fixture(), controller = fixture.controller()
            var payload = ProtoMessage(); payload.set(3,"INTERRUPTED"); payload.set(10,text)
            controller.recordSessionEnd(.init(route:fixture.sessionID,type:.ended,sequence:2,payload:payload,generation:UUID(),recipientSealed:true))
            XCTAssertEqual(controller.status,"会话已中断"); XCTAssertFalse(controller.canInput)
            XCTAssertNil(controller.protocolDiagnostic); XCTAssertNotNil(controller.hostEnd?.diagnosticNotice); XCTAssertNil(controller.error)
        }
    }
    func testNormalHostEndReplacesStaleRetryMessage() throws {
        let fixture = try Fixture(), controller = fixture.controller()
        controller.invalidate("主机历史同步超时，可从菜单重新连接。")
        var payload = ProtoMessage(); payload.set(3,"EXITED")
        controller.recordSessionEnd(.init(route:fixture.sessionID,type:.ended,sequence:2,payload:payload,generation:UUID(),recipientSealed:true))
        XCTAssertEqual(controller.status,"已结束")
        XCTAssertNil(controller.error)
        XCTAssertFalse(controller.canTerminate)
        XCTAssertFalse(controller.canInput)
    }
    func testEndedFrameSurvivesLocalCommitFailureWhileInputRemainsFenced() async throws {
        let fixture = try Fixture(), state = SecureState(scope:"diagnostic-snapshot-" + UUID().uuidString)
        let core = try XCTUnwrap(TLTerminalBridge(columns:40,rows:6,sequence:1))
        try core.applyData(Data("owned committed frame".utf8),kind:1,sequence:1,columns:0,rows:0)
        try state.save(PersistedTerminalSnapshot(version:1,ack:1,localInputEpoch:0,snapshot:XCTUnwrap(core.exportSnapshot())),name:PersistedTerminalSnapshot.storageName(fixture.sessionID))
        let controller = fixture.controller(state:state)
        do { try await controller.open(automaticallyRequestControl:false); XCTFail("Fixture must stay disconnected") } catch { }
        let before = try XCTUnwrap(controller.frame)
        var payload = ProtoMessage(); payload.set(3,"INTERRUPTED"); payload.set(10,TerminalProtocolDiagnosticTests.extended)
        controller.recordSessionEnd(.init(route:fixture.sessionID,type:.ended,sequence:2,payload:payload,generation:UUID(),recipientSealed:true))
        controller.invalidate("fixture commit unavailable",preservingFrame:true)
        XCTAssertEqual(controller.frame?.cells.map(\.text),before.cells.map(\.text))
        XCTAssertTrue(controller.frame?.cells.map(\.text).joined().contains("owned committed frame") == true)
        XCTAssertFalse(controller.canInput); XCTAssertNotNil(controller.protocolDiagnostic)
        do { try await controller.requestControl(); XCTFail("Ended session acquired control") } catch { }
        controller.close()
    }
    func testDiagnosticDetailRendersWithoutAccountOrRemoteContent() async throws {
        let diagnostic = try XCTUnwrap(TerminalProtocolDiagnostic.parse(TerminalProtocolDiagnosticTests.extended))
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let previous = scene.windows.first(where: \.isKeyWindow), window = UIWindow(windowScene:scene)
        window.rootViewController = UIHostingController(rootView:TerminalProtocolDiagnosticView(diagnostic:diagnostic))
        window.overrideUserInterfaceStyle = .dark
        window.makeKeyAndVisible()
        defer { window.isHidden = true; previous?.makeKeyAndVisible() }
        try await Task.sleep(for:.milliseconds(300))
        window.layoutIfNeeded()
        let image = UIGraphicsImageRenderer(bounds:window.bounds).image { _ in window.drawHierarchy(in:window.bounds,afterScreenUpdates:true) }
        XCTAssertGreaterThan(try XCTUnwrap(image.pngData()).count,1000)
        let attachment = XCTAttachment(image:image); attachment.name="terminal-diagnostic-local-detail"; attachment.lifetime = .keepAlways; add(attachment)
    }
}
