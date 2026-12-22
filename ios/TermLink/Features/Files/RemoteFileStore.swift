// SPDX-License-Identifier: GPL-3.0-only
import CryptoKit
import Foundation
import Combine

@MainActor final class RemoteFileStore: ObservableObject {
    @Published private(set) var entries:[RemoteEntry]=[]
    @Published private(set) var downloads:[DownloadRecord]=[]
    @Published var pcID:UUID?
    @Published var path=""
    @Published var query=""
    @Published var busy=false
    @Published var error:String?
    @Published var nextOffset:Int64?
    @Published var parentPath:String?
    private struct Job { let ticket: FileDownloadTicket; let task: Task<Void, Never> }
    private var jobs: [UUID: Job] = [:], cancellations: [UUID: Job] = [:]
    private var recovery: Task<Void, Never>?
    private var authority = FileDownloadAuthority()
    private let persistence = FileDownloadPersistence()
    private var revision: UInt64 = 0, favoritesRevision: UInt64 = 0
    private var restored = false
    @Published private var verified = Set<UUID>()
    @Published private(set) var activeDownloads = Set<UUID>()
    private var favorites:[String:[String]]=[:]
    private unowned let product:ProductStore
    private var epoch=UUID()
    lazy var cliCreation = CLICreationStore(product: product)
    init(product:ProductStore){self.product=product}
    func restore() async {
        guard !restored else { return }; restored = true
        let owner = epoch, generation = authority.generation, state = product.privateState
        do {
            let (saved, savedFavorites) = try await persistence.load(state, generation: generation)
            guard owner == epoch else { return }
            var ids = Set(downloads.map(\.id))
            downloads += saved.filter { ids.insert($0.id).inserted }.map { record in
                var next = record
                if !["COMPLETED", "CANCELLED"].contains(next.status) { next.status = "RESUMING"; next.error = "等待重新确认下载结果。" }
                return next
            }
            if favorites.isEmpty { favorites = savedFavorites }
            // Completed history stays usable offline; only near-finished tasks query the server.
            recovery = Task { [weak self] in
                for item in saved where item.status != "CANCELLED" {
                    guard let self, self.epoch == owner, !Task.isCancelled else { return }
                    guard let current = self.downloads.first(where: { $0.id == item.id }), self.jobs[item.id] == nil,
                          current.status != "CANCELLED" else { continue }
                    if current.status == "COMPLETED" {
                        if let task = self.verifyCompleted(current) { await task.value }
                    } else if FileDownloadRecovery.shouldRecoverAutomatically(item), let api = self.product.api, let identity = self.product.identity {
                        let receiver = FileTransferReceiver(api: api, identity: identity, record: current)
                        if let task = self.start(current, receiver: receiver, recoveryOnly: true) { await task.value }
                    }
                }
            }
        } catch is CancellationError {} catch { if owner == epoch { product.report(error) } }
    }
    private func saveDownloads() async throws {
        revision &+= 1
        try await persistence.save(downloads, state: product.privateState, generation: authority.generation, revision: revision)
    }
    func reset() {
        epoch = UUID(); authority.reset(); restored = false; verified = []; revision = 0; favoritesRevision = 0
        cliCreation.reset(); recovery?.cancel(); recovery = nil
        jobs.values.forEach { $0.task.cancel() }; cancellations.values.forEach { $0.task.cancel() }
        jobs = [:]; cancellations = [:]; activeDownloads = []; entries = []; downloads = []
        pcID = nil; path = ""; query = ""; busy = false; error = nil; favorites = [:]
    }
    func pause() { recovery?.cancel(); jobs.values.forEach { $0.task.cancel() } }
    var currentFavorites:[String]{guard let pcID else{return []};return favorites[pcID.uuidString] ?? []}
    func toggleFavorite() {
        guard let pcID, !path.isEmpty else { return }
        var values = currentFavorites
        if values.contains(path) { values.removeAll { $0 == path } } else { values.insert(path, at: 0) }
        favorites[pcID.uuidString] = Array(values.prefix(128)); favoritesRevision &+= 1
        let snapshot = favorites, state = product.privateState, generation = authority.generation, version = favoritesRevision, owner = epoch
        Task { do { try await persistence.saveFavorites(snapshot, state: state, generation: generation, revision: version) }
            catch is CancellationError {} catch { if owner == epoch { product.report(error) } } }
    }
    func list(pc:UUID,path:String,offset:Int64=0) async {
        guard !busy else{return};let owner=epoch;busy=true;defer{if owner==epoch{busy=false}};error=nil
        do{
            let value=try await operation(pc:pc,kind:"LIST",path:path,extra:["offset":.number(Double(offset)),"query":.string(query)])
            guard owner==epoch else{return}
            let result=value["result"];guard result["entries"].array.count<=4096,result["current_path"].string.utf8.count<=4096,result["next_offset"] == .null || result["next_offset"].integer>offset else{throw ClientError.limitExceeded}
            for entry in result["entries"].array{guard ["file","directory"].contains(entry["kind"].string),!entry["path"].string.isEmpty,entry["path"].string.utf8.count<=4096,!entry["path"].string.contains("\0") else{throw ClientError.invalidResponse("remote file entry")}}
            pcID=pc;self.path=result["current_path"].string;parentPath=result["parent_path"] == .null ? nil:result["parent_path"].string
            let next=result["entries"].array.map(RemoteEntry.init);var ids=Set<String>();entries=(offset==0 ? next:entries+next).filter{ids.insert($0.id).inserted}
            nextOffset=result["next_offset"] == .null ? nil:result["next_offset"].integer
        }catch{if owner==epoch{self.error=error.localizedDescription}}
    }
    func operation(pc:UUID,kind:String,path:String,extra:[String:JSONValue]=[:]) async throws -> JSONValue {
        guard let api=product.api,path.utf8.count<=4096,!path.contains("\0"),extra["query", default: .string("")].string.utf8.count<=512 else{throw ClientError.limitExceeded}
        guard let target=product.pcs.first(where:{$0.id==pc}),
              kind == "OPEN_TERMINAL" ? target.canCreateTerminal:target.canBrowseFiles else{throw ClientError.readOnly}
        let owner=epoch
        var body=extra;body["operation"] = .string(kind);body["path"] = .string(path)
        let created=try await api.request("/v1/pcs/\(pc)/file-operations",method:"POST",body:.object(body),idempotency:UUID())
        guard owner==epoch else{throw CancellationError()}
        guard let id=UUID(uuidString:created["file_operation"]["id"].string) else{throw ClientError.invalidResponse("file operation ID")}
        return try await wait(pc:pc,id:id,initial:created)
    }
    func wait(pc:UUID,id:UUID,initial:JSONValue) async throws -> JSONValue {
        guard let api=product.api else{throw ClientError.authentication};let owner=epoch;var result=initial
        for _ in 0..<120 {
            try Task.checkCancellation();guard owner==epoch else{throw CancellationError()};let task=result["file_operation"]
            guard task["id"].string.lowercased()==id.uuidString.lowercased() else{throw ClientError.protocolViolation("file operation changed")}
            switch task["status"].string{
            case "SUCCEEDED":return task
            case "FAILED","EXPIRED","CANCELLED":throw ClientError.unavailable(task["error"].string.isEmpty ? "电脑文件操作未完成。":task["error"].string)
            case "PENDING","PROCESSING":break
            default:throw ClientError.invalidResponse("file operation status")
            }
            try await Task.sleep(for:.milliseconds(500));result=try await api.request("/v1/pcs/\(pc)/file-operations/\(id)")
        }
        throw ClientError.unavailable("文件操作结果待确认。")
    }
    /// Directory selection owns its own presentation state; querying here must
    /// not change Files-page navigation, search, favorites, or active downloads.
    func cliDirectoryPage(pc: UUID, path: String, offset: Int64 = 0, query: String = "") async throws -> CLIDirectoryPage {
        guard let target=product.pcs.first(where:{$0.id==pc}),target.canBrowseFiles,offset>=0,
              query.utf8.count<=512,query.count<=128,!query.contains("\0") else{throw ClientError.readOnly}
        try CLIPath.validate(path,platform:target.platform,allowRoots:true)
        let value=try await operation(pc:pc,kind:"LIST",path:path,extra:["offset":.number(Double(offset)),"query":.string(query)])
        guard value["operation"].string=="LIST",value["path"].string==path,
              UUID(uuidString:value["pc_id"].string)==pc,
              UUID(uuidString:value["requester_device_id"].string)==product.identity?.id else{throw ClientError.protocolViolation("CLI directory operation")}
        return try CLIDirectoryPage.decode(value,platform:target.platform,offset:offset)
    }
    func openShell(pc:UUID,path:String,command:String) async throws {
        let owner=epoch
        guard let id=try await cliCreation.create(pc:pc,path:path,commandID:command) else {
            if cliCreation.request?.complete == true { throw ClientError.unavailable(cliCreation.statusText + (cliCreation.request?.failure ?? "")) }
            throw ClientError.unavailable("创建结果尚未确认，原请求已保存。请在此电脑的“新建 CLI”中查询原回执。")
        }
        guard owner==epoch else{throw CancellationError()}
        await openCreatedShell(pc:pc,session:id)
    }
    func openCreatedShell(pc: UUID, session: UUID) async {
        let owner=epoch
        await product.refreshCatalogs();guard owner==epoch else{return}
        if let item=product.sessions.first(where:{$0.pcID==pc && $0.id==session}){await product.open(item)}
    }
    func download(_ entry:RemoteEntry,pc:PC) async throws {
        guard pc.canBrowseFiles else{throw ClientError.readOnly}
        guard let api=product.api,let identity=product.identity,let device=product.devices.first(where:{$0.id==pc.deviceID}) else{throw ClientError.authentication}
        let owner=epoch
        let created=try await api.request("/v1/pcs/\(pc.id)/file-operations",method:"POST",body:.object(["operation":.string("DOWNLOAD"),"path":.string(entry.id)]),idempotency:UUID())
        guard owner==epoch else{throw CancellationError()}
        guard let id=UUID(uuidString:created["file_operation"]["id"].string) else{throw ClientError.invalidResponse("download ID")}
        let name=entry.name.replacingOccurrences(of:"/",with:"_").replacingOccurrences(of:"\\",with:"_")+(entry.directory ? ".zip":"")
        let record=DownloadRecord(id:UUID(),pcID:pc.id,operationID:id,path:entry.id,filename:name,directoryZIP:entry.directory,expectedBytes:0,received:0,status:"PREPARING",digest:Data())
        try FileTransferDescriptor.validateIdentity(created, record: record, requester: identity.id)
        downloads.append(record); try await saveDownloads()
        guard owner == epoch else { throw CancellationError() }
        _ = start(record, receiver: FileTransferReceiver(api: api, identity: identity, pc: pc, device: device, record: record))
    }
    func retry(_ id: UUID) {
        guard !activeDownloads.contains(id), let record = downloads.first(where: { $0.id == id }), record.status != "CANCELLED" else { return }
        if record.status == "COMPLETED" { _ = verifyCompleted(record); return }
        guard let pc = product.pcs.first(where: { $0.id == record.pcID }), let device = product.devices.first(where: { $0.id == pc.deviceID }),
              let api = product.api, let identity = product.identity else { return }
        _ = start(record, receiver: FileTransferReceiver(api: api, identity: identity, pc: pc, device: device, record: record))
    }
    @discardableResult private func verifyCompleted(_ record: DownloadRecord) -> Task<Void, Never>? {
        guard record.status == "COMPLETED", jobs[record.id] == nil, cancellations[record.id] == nil else { return nil }
        let ticket = authority.begin(record.id); activeDownloads.insert(record.id); verified.remove(record.id)
        let task = Task { [weak self] in
            guard let self else { return }
            defer {
                if self.jobs[record.id]?.ticket == ticket { self.jobs.removeValue(forKey: record.id) }
                if self.authority.generation == ticket.generation, self.jobs[record.id] == nil { self.activeDownloads.remove(record.id) }
            }
            do {
                let completed = try await FileDownloadRecovery.confirmedLocally(record, url: FileDownloadDestination.url(record))
                try Task.checkCancellation(); try await self.update(completed, ticket: ticket)
            } catch {
                guard self.authority.contains(ticket) else { return }
                var saved = record
                saved.error = error is CancellationError ? "本机校验已暂停，可重新校验。" : "本机文件未通过校验，暂不能导出。可重新校验或移除记录。"
                do { try await self.update(saved, ticket: ticket) } catch is CancellationError {} catch { self.product.report(error) }
            }
        }
        jobs[record.id] = .init(ticket: ticket, task: task)
        return task
    }
    @discardableResult private func start(_ record: DownloadRecord, receiver: FileTransferReceiver, recoveryOnly: Bool = false) -> Task<Void, Never>? {
        guard jobs[record.id] == nil, cancellations[record.id] == nil else { return nil }
        let ticket = authority.begin(record.id); activeDownloads.insert(record.id); verified.remove(record.id)
        var started = record; started.status = recoveryOnly ? "VERIFYING" : "PREPARING"; started.error = nil
        if let index = downloads.firstIndex(where: { $0.id == record.id }) { downloads[index] = started }
        let task = Task { [weak self] in
            guard let self else { return }
            defer {
                if self.jobs[record.id]?.ticket == ticket { self.jobs.removeValue(forKey: record.id) }
                if self.authority.generation == ticket.generation, self.jobs[record.id] == nil, self.cancellations[record.id] == nil { self.activeDownloads.remove(record.id) }
            }
            do {
                try await self.update(started, ticket: ticket)
                let completed: DownloadRecord?
                if recoveryOnly { completed = try await receiver.restoreCompleted() }
                else { completed = try await receiver.receive { [weak self] value in
                    guard let self else { throw CancellationError() }; try await self.update(value, ticket: ticket)
                } }
                try Task.checkCancellation()
                guard self.authority.contains(ticket) else { return }
                if let completed { try await self.update(completed, ticket: ticket) }
                else {
                    var current = await receiver.snapshot; current.status = "RESUMING"; current.error = "已暂停，可查询并续传。"
                    try await self.update(current, ticket: ticket)
                }
            } catch {
                guard self.authority.contains(ticket) else { return }
                var current = await receiver.snapshot
                current.status = error is CancellationError || Task.isCancelled ? "RESUMING" : "FAILED"
                current.error = current.status == "RESUMING" ? "已暂停，可查询并续传。" : error.localizedDescription
                do { try await self.update(current, ticket: ticket) } catch is CancellationError {} catch { self.product.report(error) }
            }
        }
        jobs[record.id] = .init(ticket: ticket, task: task)
        return task
    }
    private func update(_ value: DownloadRecord, ticket: FileDownloadTicket) async throws {
        guard authority.contains(ticket), let index = downloads.firstIndex(where: { $0.id == value.id }) else { throw CancellationError() }
        downloads[index] = value
        try await saveDownloads()
        guard authority.contains(ticket) else { throw CancellationError() }
        if value.status == "COMPLETED", value.error == nil { verified.insert(value.id) }
    }
    func cancel(_ id: UUID) {
        guard cancellations[id] == nil, let record = downloads.first(where: { $0.id == id }), !["COMPLETED", "CANCELLED"].contains(record.status),
              let api = product.api, let identity = product.identity else { return }
        let previous = jobs[id]?.task
        previous?.cancel(); verified.remove(id)
        let ticket = authority.begin(id); activeDownloads.insert(id)
        let task = Task { [weak self] in
            guard let self else { return }
            defer {
                if self.cancellations[id]?.ticket == ticket { self.cancellations.removeValue(forKey: id) }
                if self.authority.generation == ticket.generation, self.jobs[id] == nil, self.cancellations[id] == nil { self.activeDownloads.remove(id) }
            }
            do {
                var cancelling = record; cancelling.status = "CANCELLING"; cancelling.error = nil
                try await self.update(cancelling, ticket: ticket)
                await previous?.value
                try Task.checkCancellation()
                let result: JSONValue
                do { result = try await api.request("/v1/pcs/\(record.pcID)/file-operations/\(record.operationID)", method: "DELETE", idempotency: UUID()) }
                catch let error as APIError where error.status == 409 {
                    let receiver = FileTransferReceiver(api: api, identity: identity, record: record)
                    guard let completed = try await receiver.restoreCompleted() else { throw error }
                    try await self.update(completed, ticket: ticket); return
                }
                try FileTransferDescriptor.validateIdentity(result, record: record, requester: identity.id)
                guard result["file_operation"]["status"].string == "CANCELLED" else { throw ClientError.unavailable("取消结果尚未确认，请重新查询。") }
                var cancelled = record; cancelled.status = "CANCELLED"; cancelled.error = nil
                try await self.update(cancelled, ticket: ticket)
            } catch {
                guard self.authority.contains(ticket) else { return }
                var failed = self.downloads.first(where: { $0.id == id }) ?? record
                failed.status = "RESUMING"; failed.error = "取消结果尚未确认，请重新查询。"
                do { try await self.update(failed, ticket: ticket) } catch is CancellationError {} catch { self.product.report(error) }
            }
        }
        cancellations[id] = .init(ticket: ticket, task: task)
    }
    func removeRecord(_ id: UUID) {
        guard !activeDownloads.contains(id), let record = downloads.first(where: { $0.id == id }) else { return }
        let ticket = authority.begin(id); activeDownloads.insert(id); verified.remove(id)
        Task {
            defer { if authority.contains(ticket) { activeDownloads.remove(id) } }
            do {
                try await FileDownloadDestination.remove(record)
                guard authority.contains(ticket) else { return }
                downloads.removeAll { $0.id == id }
                try await saveDownloads()
                guard authority.contains(ticket) else { return }
                authority.retire(id); activeDownloads.remove(id)
            } catch { if authority.contains(ticket) { product.report(error) } }
        }
    }
    func canExport(_ record: DownloadRecord) -> Bool {
        verified.contains(record.id) && record.status == "COMPLETED" && downloads.contains {
            $0.id == record.id && $0.status == "COMPLETED" && $0.digest == record.digest && $0.expectedBytes == record.expectedBytes
        }
    }
    func localFile(_ record: DownloadRecord) throws -> URL {
        guard canExport(record) else { throw ClientError.unavailable("请先重新确认并校验本机下载。") }
        return try FileDownloadDestination.url(record)
    }
}

actor FileTransferReceiver {
    let api: APIClient, identity: DeviceIdentity
    let pc: PC?, device: DeviceRecord?
    private var record: DownloadRecord
    var snapshot: DownloadRecord { record }
    init(api: APIClient, identity: DeviceIdentity, pc: PC? = nil, device: DeviceRecord? = nil, record: DownloadRecord) {
        self.api = api; self.identity = identity; self.pc = pc; self.device = device; self.record = record
    }
    nonisolated static func cacheURL(_ record: DownloadRecord) throws -> URL { try FileDownloadDestination.url(record) }
    private func receive(_ socket: URLSessionWebSocketTask) async throws -> URLSessionWebSocketTask.Message {
        try await withTaskCancellationHandler(operation: {
            try await withThrowingTaskGroup(of: URLSessionWebSocketTask.Message.self) { group in
                group.addTask { try await socket.receive() }
                group.addTask { try await Task.sleep(for: .seconds(30)); socket.cancel(with: .goingAway, reason: nil); throw ClientError.unavailable("文件传输超时，可重新查询并续传。") }
                defer { group.cancelAll() }; return try await group.next()!
            }
        }, onCancel: { socket.cancel(with: .goingAway, reason: nil) })
    }
    func restoreCompleted() async throws -> DownloadRecord? {
        try Task.checkCancellation()
        let response = try await api.request("/v1/pcs/\(record.pcID)/file-operations/\(record.operationID)")
        return try await FileDownloadRecovery.completed(response, record: record, requester: identity.id, url: Self.cacheURL(record))
    }
    private func waitUntilPrepared() async throws -> FileTransferDescriptor? {
        for _ in 0..<120 {
            try Task.checkCancellation()
            let value = try await api.request("/v1/pcs/\(record.pcID)/file-operations/\(record.operationID)")
            if value["file_operation"]["status"].string == "SUCCEEDED" {
                guard let completed = try await FileDownloadRecovery.completed(value, record: record, requester: identity.id, url: Self.cacheURL(record)) else { throw ClientError.protocolViolation("file completion") }
                record = completed; return nil
            }
            if let descriptor = try FileTransferDescriptor.prepared(value, record: record, requester: identity.id) { return descriptor }
            try await Task.sleep(for: .milliseconds(500))
        }
        throw ClientError.unavailable("电脑仍在准备文件，可重新查询并续传。")
    }
    func receive(progress: @MainActor @Sendable (DownloadRecord) async throws -> Void) async throws -> DownloadRecord {
        do {
            record.status = "PREPARING"; record.error = nil
            guard let descriptor = try await waitUntilPrepared() else { return record }
            record.expectedBytes = descriptor.size; record.digest = descriptor.digest
            try await progress(record)
            try await receivePrepared(descriptor, progress: progress)
            for _ in 0..<120 {
                try Task.checkCancellation()
                let value = try await api.request("/v1/pcs/\(record.pcID)/file-operations/\(record.operationID)")
                try FileTransferDescriptor.validateIdentity(value, record: record, requester: identity.id)
                if value["file_operation"]["status"].string == "SUCCEEDED" {
                    _ = try FileTransferDescriptor.completed(value, record: record, requester: identity.id)
                    record.status = "COMPLETED"; record.error = nil; return record
                }
                _ = try FileTransferDescriptor.prepared(value, record: record, requester: identity.id)
                try await Task.sleep(for: .milliseconds(500))
            }
            throw ClientError.unavailable("文件操作结果待确认。")
        } catch {
            let failure = error
            try Task.checkCancellation()
            // The complete ACK may have reached the host before a disconnect.
            if let completed = try? await restoreCompleted() { record = completed; return completed }
            throw failure
        }
    }
    private func receivePrepared(_ descriptor: FileTransferDescriptor, progress: @MainActor @Sendable (DownloadRecord) async throws -> Void) async throws {
        guard let pc, let device, pc.id == record.pcID else { throw ClientError.readOnly }
        let file = try FileDownloadDestination(url: FileDownloadDestination.url(record, create: true), create: true)
        guard file.committed <= descriptor.size else { throw ClientError.protocolViolation("file length") }
        let id = record.operationID, keyID = Data("file-transfer-v2:\(id.uuidString.replacingOccurrences(of: "-", with: "").lowercased()):\(pc.keyEpoch)".utf8)
        let pair = try SessionCrypto.pairwise(identity: identity, peer: device.exchangeKey, pc: device.id, mobile: identity.id, epoch: pc.keyEpoch)
        func transferKey(_ direction: UInt8) -> SymmetricKey { SessionCrypto.derive(pair, info: Data("TERMLINK-FILE-TRANSFER-KEY-V2\0".utf8) + id.bytes + Data([direction]) + Data.bigEndian(UInt64(pc.keyEpoch)) + keyID) }
        let receiveKey = transferKey(1), sendKey = transferKey(2)
        let signed = try await api.signedRequest(path: "/v1/file-transfers", method: "GET")
        let request = try MobileRelayProtocol.webSocketRequest(signed, channel: .files)
        let delegate = NoRedirectDelegate(), session = URLSession(configuration: .ephemeral, delegate: delegate, delegateQueue: nil)
        let socket = session.webSocketTask(with: request); socket.maximumMessageSize = 1_048_575; socket.resume()
        defer { socket.cancel(with: .goingAway, reason: nil); session.invalidateAndCancel() }
        let hello = JSONValue.object(["role": .string("android"), "transfer_id": .string(id.uuidString.lowercased()), "protocol_versions": .array([.number(2)]), "capabilities": .array([.string("e2ee"), .string("resume_offset_v2")])])
        try await socket.send(.string(String(decoding: try hello.data(), as: UTF8.self)))
        guard case .string(let welcome) = try await receive(socket), try JSONValue.decode(Data(welcome.utf8))["protocol_version"].integer == 2 else { throw ClientError.protocolViolation("file welcome") }
        var incoming: UInt64 = 0, outgoing = UInt64(Date().timeIntervalSince1970 * 1000) * 1024
        var offered = false, updates = FileDownloadProgress()
        func send(_ type: UInt64, _ body: ProtoMessage) async throws {
            try Task.checkCancellation()
            outgoing += 1; let payload = try FileTransferWire.payload(type: type, body: body)
            var message = ProtoMessage(); message.set(1, UInt64(2)); message.set(2, id.bytes); message.set(3, identity.id.bytes); message.set(4, pc.deviceID.bytes)
            message.set(5, type); message.set(6, outgoing); message.set(7, UInt64(pc.keyEpoch)); message.set(8, keyID); message.set(9, try SessionCrypto.random(12))
            message.set(10, try SessionCrypto.seal(payload.encoded(), key: sendKey, nonce: message.bytes(9), aad: message.encoded()))
            try await socket.send(.data(message.encoded()))
        }
        while !Task.isCancelled {
            guard case .data(let data) = try await receive(socket) else { throw ClientError.protocolViolation("file frame") }
            let message = try ProtoMessage(data); try message.validateSingular(Set(1...10))
            guard message.uint(1) == 2, message.bytes(2) == id.bytes, message.bytes(3) == pc.deviceID.bytes, message.bytes(4) == identity.id.bytes,
                  message.uint(6) > incoming, message.uint(7) == UInt64(pc.keyEpoch), message.bytes(8) == keyID else { throw ClientError.protocolViolation("file route") }
            incoming = message.uint(6)
            let payload = try ProtoMessage(SessionCrypto.open(message.bytes(10), key: receiveKey, nonce: message.bytes(9), aad: message.encoded(excluding: [10])))
            let type = message.uint(5); guard (1...8).contains(type) else { throw ClientError.protocolViolation("file type") }
            let body = try ProtoMessage(payload.bytes(Int(type)))
            switch type {
            case 1:
                guard try body.text(1) == descriptor.filename, body.uint(2) == descriptor.size, body.bytes(3) == descriptor.digest,
                      body.uint(5) == 256 * 1024, body.uint(4) == (record.directoryZIP ? 1 : 0), file.committed <= body.uint(2), !offered else { throw ClientError.protocolViolation("file offer") }
                record.received = file.committed; record.status = "DOWNLOADING"; record.error = nil; offered = true
                _ = updates.shouldPublish(record); try await progress(record)
                var response = ProtoMessage(); response.set(1, file.committed); try await send(2, response)
            case 3:
                guard offered else { throw ClientError.protocolViolation("file chunk") }
                record.received = try file.append(body.bytes(2), offset: body.uint(1), expected: record.expectedBytes)
                if updates.shouldPublish(record) { try await progress(record) }
                var ack = ProtoMessage(); ack.set(1, file.committed); try await send(4, ack)
            case 5:
                guard offered, file.committed == record.expectedBytes, body.uint(1) == file.committed, body.bytes(2) == record.digest else { throw ClientError.protocolViolation("file completion") }
                record.status = "VERIFYING"; try await progress(record)
                try file.verify(size: record.expectedBytes, digest: record.digest)
                var ack = ProtoMessage(); ack.set(1, file.committed); ack.set(2, record.digest); try await send(6, ack); return
            case 7, 8: throw ClientError.unavailable("电脑停止了文件传输。")
            default: throw ClientError.protocolViolation("file message type")
            }
        }
        throw CancellationError()
    }
}

/// Presence matters for a Resume message whose committed offset is zero.
enum FileTransferWire {
    static func payload(type: UInt64, body: ProtoMessage) throws -> ProtoMessage {
        guard (1...8).contains(type) else { throw ClientError.protocolViolation("file type") }
        var payload = ProtoMessage(); payload.add(Int(type), body.encoded()); return payload
    }
}

struct FileTransferDescriptor {
    let filename: String, size: UInt64, digest: Data
    static func validateIdentity(_ response: JSONValue, record: DownloadRecord, requester: UUID) throws {
        let value = response["file_operation"]
        guard value["id"].string.lowercased() == record.operationID.uuidString.lowercased(),
              value["pc_id"].string.lowercased() == record.pcID.uuidString.lowercased(),
              value["requester_device_id"].string.lowercased() == requester.uuidString.lowercased(),
              value["operation"].string == "DOWNLOAD", value["path"].string == record.path else { throw ClientError.protocolViolation("file operation identity") }
    }
    static func prepared(_ response: JSONValue, record: DownloadRecord, requester: UUID) throws -> Self? {
        try validateIdentity(response, record: record, requester: requester)
        let status = response["file_operation"]["status"].string
        guard ["PENDING", "PROCESSING"].contains(status) else { throw ClientError.unavailable("文件任务已结束，不能重新连接传输。") }
        if response["transfer"] == .null { return nil }
        guard status == "PROCESSING" else { throw ClientError.protocolViolation("file transfer descriptor") }
        return try decode(response["transfer"], record: record)
    }
    static func completed(_ response: JSONValue, record: DownloadRecord, requester: UUID) throws -> Self {
        try validateIdentity(response, record: record, requester: requester)
        guard response["file_operation"]["status"].string == "SUCCEEDED", record.digest.count == 32, record.expectedBytes <= 5 << 30 else { throw ClientError.protocolViolation("saved file completion") }
        // The HTTP contract permits a terminal operation without a transfer descriptor.
        if response.object["transfer"] == nil { return .init(filename: record.filename, size: record.expectedBytes, digest: record.digest) }
        return try decode(response["transfer"], record: record)
    }
    private static func decode(_ transfer: JSONValue, record: DownloadRecord) throws -> Self {
        guard transfer["protocol"].string == "REALTIME_V2", transfer["transfer_id"].string.lowercased() == record.operationID.uuidString.lowercased(),
              case .number(let size) = transfer["size_bytes"], size.isFinite, size >= 0, size <= Double(5 << 30), size.rounded(.towardZero) == size,
              transfer["directory_zip"] == .bool(record.directoryZIP), let digest = try? Data(base64URL: transfer["sha256"].string), digest.count == 32 else { throw ClientError.protocolViolation("file transfer descriptor") }
        let filename = transfer["filename"].string
        guard !filename.isEmpty, filename.utf8.count <= 1024, filename != ".", filename != "..", !filename.contains("/"), !filename.contains("\\"), !filename.contains("\0") else { throw ClientError.protocolViolation("file transfer filename") }
        if !record.digest.isEmpty { guard record.digest == digest, record.expectedBytes == UInt64(size) else { throw ClientError.protocolViolation("resume content changed") } }
        return .init(filename: filename, size: UInt64(size), digest: digest)
    }
}
