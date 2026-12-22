// SPDX-License-Identifier: GPL-3.0-only
import XCTest
@testable import TermLink

final class AIStrategyTests: XCTestCase {
    private func agent(_ id: String = "zcode", strategy: String = "native", status: String = "available",
                       history: Bool = true) -> JSONValue {
        .object(["id": .string(id), "strategy": .string(strategy), "status": .string(status), "nativeHistory": .bool(history)])
    }

    func testZCodeUsesTheSameNativePolicyAsOtherAgents() throws {
        let all = ["codex", "claude", "zcode", "opencode", "grok", "agy", "gemini", "copilot", "qwen", "kimi", "cursor", "kiro"]
        for id in all {
            let native = agent(id), catalog = JSONValue.object(["agents": .array([native])])
            XCTAssertTrue(AgentBrand.available(native))
            XCTAssertNoThrow(try AgentBrand.requireNativeAgent(catalog, agent: id))
            XCTAssertNoThrow(try AgentBrand.requireNativeAgent(catalog, agent: id, history: true))
            XCTAssertNotNil(AgentBrand.asset(id), "Missing asset mapping for \(id)")
            for strategy in ["desktop_remote", "local_cli", "", "future_strategy"] {
                XCTAssertFalse(AgentBrand.available(agent(id, strategy: strategy)))
            }
            XCTAssertFalse(AgentBrand.available(agent(id, status: "detected")))
        }
        XCTAssertEqual(AgentBrand.asset("ZCode"), "ai_agent_zcode")
        XCTAssertEqual(AgentBrand.asset("Antigravity"), "ai_agent_agy")
        XCTAssertEqual(AgentBrand.asset("Gemini CLI"), "ai_agent_gemini")
        XCTAssertEqual(AgentBrand.asset("GitHub Copilot"), "ai_agent_copilot")
        XCTAssertEqual(AgentBrand.asset("Qwen Code"), "ai_agent_qwen")
        XCTAssertEqual(AgentBrand.asset("Kimi CLI"), "ai_agent_kimi")
        XCTAssertEqual(AgentBrand.asset("Cursor Agent"), "ai_agent_cursor")
        XCTAssertEqual(AgentBrand.asset("Kiro CLI"), "ai_agent_kiro")
    }

    @MainActor func testIncrementalSyncRequestsAndDeltaWebUpdates() throws {
        let pc = UUID(), sessionID = UUID().uuidString
        func conversation(watch: Bool, changes: Bool, stream: String, cursor: String, messages: [JSONValue]) -> AIConversation {
            AIConversation(raw: .object([
                "id": .string(sessionID), "kind": .string("ai"), "agentId": .string("agy"), "agentName": .string("Antigravity"),
                "state": .string("idle"), "streamId": .string(stream), "cursor": .string(cursor),
                "capabilities": .object(["watch": .bool(watch), "changes": .bool(changes)]),
                "messages": .array(messages),
            ]), pcID: pc)
        }
        let msg1 = JSONValue.object(["id": .string("m1"), "role": .string("assistant"), "kind": .string("text"), "text": .string("hello"), "fullLength": .number(5)])
        let msg1Updated = JSONValue.object(["id": .string("m1"), "role": .string("assistant"), "kind": .string("text"), "text": .string("hello world"), "fullLength": .number(11)])
        let msg2 = JSONValue.object(["id": .string("m2"), "role": .string("user"), "kind": .string("text"), "text": .string("next"), "fullLength": .number(4)])

        let watchConv = conversation(watch: true, changes: true, stream: "s1", cursor: "7", messages: [msg1])
        let watchReq = AIWorkspace.syncRequestBody(host: "h1", sessionID: sessionID, current: watchConv, watch: true, selected: sessionID)
        XCTAssertEqual(watchReq["action"], .string("watch"))
        XCTAssertEqual(watchReq["streamId"], .string("s1"))
        XCTAssertEqual(watchReq["cursor"], .string("7"))

        let changesReq = AIWorkspace.syncRequestBody(host: "h1", sessionID: sessionID, current: watchConv, watch: false, selected: sessionID)
        XCTAssertEqual(changesReq["action"], .string("changes"))

        let legacyConv = conversation(watch: false, changes: false, stream: "s1", cursor: "7", messages: [msg1])
        let pollReq = AIWorkspace.syncRequestBody(host: "h1", sessionID: sessionID, current: legacyConv, watch: true, selected: sessionID)
        XCTAssertEqual(pollReq["action"], .string("poll"))

        var updates = AIWebUpdates()
        let first = updates.encode(session: watchConv, sessionObject: ["id": .string(sessionID)], uiState: .null)
        XCTAssertEqual(first["reset"], .bool(true))
        XCTAssertEqual(first["messages"].array.count, 1)
        XCTAssertEqual(first["order"].array, [.string("m1")])

        let unchanged = updates.encode(session: watchConv, sessionObject: ["id": .string(sessionID)], uiState: .null)
        XCTAssertEqual(unchanged["reset"], .bool(false))
        XCTAssertEqual(unchanged["messages"].array.count, 0)
        XCTAssertNil(unchanged.object["order"])

        let updatedConv = conversation(watch: true, changes: true, stream: "s1", cursor: "8", messages: [msg1Updated, msg2])
        let delta = updates.encode(session: updatedConv, sessionObject: ["id": .string(sessionID)], uiState: .null)
        XCTAssertEqual(delta["reset"], .bool(false))
        XCTAssertEqual(delta["messages"].array.count, 2)
        XCTAssertEqual(delta["order"].array, [.string("m1"), .string("m2")])

        let resetConv = conversation(watch: true, changes: true, stream: "s2", cursor: "1", messages: [msg1])
        let reset = updates.encode(session: resetConv, sessionObject: ["id": .string(sessionID)], uiState: .null)
        XCTAssertEqual(reset["reset"], .bool(true))
        XCTAssertEqual(reset["messages"].array.count, 1)
    }

    func testLegacyHostRequiresUpgradeWithoutGrantingNativeCapabilities() throws {
        let remote = agent(strategy: "desktop_remote")
        let old = JSONValue.object(["agents": .array([remote, agent("codex")])])
        XCTAssertTrue(AgentBrand.requiresHostUpgrade(old))
        XCTAssertFalse(AgentBrand.requiresHostUpgrade(old, agent: "codex"))
        XCTAssertThrowsError(try AgentBrand.requireNativeAgent(old, agent: "zcode")) { error in
            guard case ClientError.unavailable(let message) = error else { return XCTFail("Expected an upgrade notice") }
            XCTAssertTrue(message.contains("升级电脑端"))
        }
        XCTAssertThrowsError(try AgentBrand.requireNativeAgent(old, agent: "zcode", history: true))
        XCTAssertNoThrow(try AgentBrand.requireNativeAgent(old, agent: "codex"))
        let upgraded = JSONValue.object(["agents": .array([remote, agent(history: false)])])
        XCTAssertFalse(AgentBrand.requiresHostUpgrade(upgraded))
        XCTAssertNoThrow(try AgentBrand.requireNativeAgent(upgraded, agent: "zcode"))
        XCTAssertThrowsError(try AgentBrand.requireNativeAgent(upgraded, agent: "zcode", history: true))
    }

    @MainActor func testPersistedViewsRemoveOnlyLegacyStrategiesAndClearTheirSelection() throws {
        let pc = UUID(), nativeID = UUID().uuidString, remoteID = UUID().uuidString
        let original = JSONValue.array([
            .object(["pcID": .string(pc.uuidString), "id": .string(nativeID), "agentID": .string("zcode")]),
            .object(["pcID": .string(pc.uuidString), "id": .string("remote:\(pc):zcode"), "agentID": .string("zcode")]),
            .object(["pcID": .string(pc.uuidString), "id": .string(remoteID), "agentID": .string("zcode"), "strategy": .string("desktop_remote")]),
            .object(["pcID": .string(pc.uuidString), "id": .string("future"), "agentID": .string("codex"), "strategy": .string("future_strategy")]),
            .object(["pcID": .string(pc.uuidString), "id": .string("null-strategy"), "agentID": .string("codex"), "strategy": .null])
        ])
        let decoded = try JSONDecoder().decode([AIWorkspace.Opened].self, from: original.data())
        XCTAssertEqual(decoded.first?.strategy, "native", "Old native references without a strategy remain native")
        let migrated = AIWorkspace.Opened.retainingNative(decoded, selected: remoteID)
        XCTAssertEqual(migrated.opened.map(\.id), [nativeID]); XCTAssertNil(migrated.selected)
        XCTAssertEqual(migrated.opened.first?.agentID, "zcode")
        let persisted = try JSONEncoder().encode(migrated.opened)
        let restored = try JSONDecoder().decode([AIWorkspace.Opened].self, from: persisted)
        XCTAssertEqual(restored.map(\.id), [nativeID]); XCTAssertTrue(restored.allSatisfy(\.isNative))
        XCTAssertEqual(AIWorkspace.Opened.retainingNative(decoded, selected: nativeID).selected, nativeID)
        XCTAssertNil(AIWorkspace.Opened.retainingNative([], selected: "remote:unlisted:zcode").selected)
        XCTAssertEqual(AIWorkspace.Opened.retainingNative(restored, selected: nativeID).opened.map(\.id), [nativeID])
    }
}
