// SPDX-License-Identifier: GPL-3.0-only
import Foundation

/// Control of a catalog session that has no open terminal view still requires
/// an authenticated host subscription. No terminal bytes are ACKed by this path.
enum TerminalSessionControl {
    enum TerminationRejection: LocalizedError {
        case missing, permission, failed

        var errorDescription: String? {
            switch self {
            case .missing: return "电脑已找不到这个会话。"
            case .permission: return "当前设备没有结束此会话的管理权限。"
            case .failed: return "电脑未能结束会话。请在电脑上确认终端进程状态。"
            }
        }
    }

    static func validateTermination(_ reply: ProtoMessage) throws {
        let code = try reply.text(3)
        if reply.uint(2) == 1 && code.isEmpty { return }
        switch code {
        case "SESSION_NOT_FOUND", "TERMINAL_SESSION_NOT_FOUND": throw TerminationRejection.missing
        case "MANAGE_NOT_GRANTED": throw TerminationRejection.permission
        default: throw TerminationRejection.failed
        }
    }

    @MainActor static func confirmTermination(
        _ session: TerminalSession,
        perform: () async throws -> Void,
        lookup: () async throws -> [TerminalSession]
    ) async throws {
        do {
            try await perform()
            return
        } catch ClientError.requestUnconfirmed {
            // The request may have completed before its receipt was lost.
        } catch TerminationRejection.missing {
        } catch let error as APIError where error.status == 404 && error.code == "NOT_FOUND" {
        } catch is CancellationError where !Task.isCancelled {
            // A Relay disconnect retires pending requests without cancelling the caller.
        }
        try Task.checkCancellation()
        let catalog = try? await lookup()
        try Task.checkCancellation()
        guard let catalog, !catalog.contains(where: {
            $0.id == session.id && $0.pcID == session.pcID && $0.lifecycle == "RUNNING"
        }) else {
            throw ClientError.unavailable("暂时无法确认会话是否已结束。请在设备页刷新会话列表。")
        }
    }
    static func subscription(requestID: UUID, exchangeKey: Data) throws -> ProtoMessage {
        guard exchangeKey.count == 32 else { throw ClientError.authentication }
        var payload = ProtoMessage()
        payload.set(1, UInt64(0)); payload.set(2, exchangeKey); payload.set(4, requestID.bytes)
        for capability in ["terminal_attach_v1", "terminal_state_2_21_v2"] {
            payload.add(3, Data(capability.utf8))
        }
        return payload
    }

    @MainActor static func terminateUnopened(
        reset: () async throws -> Void,
        authorize: () async throws -> Void,
        attach: () async throws -> ProtoMessage,
        terminate: () async throws -> ProtoMessage,
        unsubscribe: () async -> Void
    ) async throws {
        // The same WebSocket can retain a cumulative ACK from a closed view.
        // Reset its server subscription before attaching from a fresh zero ACK.
        try await reset()
        try await authorize()
        do {
            try Task.checkCancellation()
            let attached = try await attach()
            let attachError = try attached.text(3)
            if attachError == "SESSION_NOT_FOUND" || attachError == "TERMINAL_SESSION_NOT_FOUND" { throw TerminationRejection.missing }
            guard attachError.isEmpty, try attached.text(2) == "terminal_state_2_21_v2" else {
                throw ClientError.unavailable("主机未确认会话订阅，未发送结束请求。")
            }
            try Task.checkCancellation()
            try validateTermination(try await terminate())
        } catch {
            await unsubscribe()
            throw error
        }
        await unsubscribe()
    }
}
