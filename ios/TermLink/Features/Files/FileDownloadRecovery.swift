// SPDX-License-Identifier: GPL-3.0-only
import CryptoKit
import Darwin
import Foundation

struct FileDownloadTicket: Equatable, Sendable {
    let generation: UInt64, recordID: UUID, token: UUID
}

struct FileDownloadAuthority {
    private(set) var generation: UInt64 = 0
    private var tokens: [UUID: UUID] = [:]
    mutating func begin(_ id: UUID) -> FileDownloadTicket {
        let token = UUID(); tokens[id] = token
        return .init(generation: generation, recordID: id, token: token)
    }
    func contains(_ ticket: FileDownloadTicket) -> Bool {
        generation == ticket.generation && tokens[ticket.recordID] == ticket.token
    }
    mutating func retire(_ id: UUID) { tokens.removeValue(forKey: id) }
    mutating func reset() { generation &+= 1; tokens = [:] }
}

/// State transitions are durable immediately; byte progress is coalesced.
struct FileDownloadProgress {
    static let byteInterval: UInt64 = 1 << 20
    static let timeInterval: TimeInterval = 0.5
    private var previous: DownloadRecord?
    private var time: TimeInterval = 0
    mutating func shouldPublish(_ record: DownloadRecord, at now: TimeInterval = ProcessInfo.processInfo.systemUptime) -> Bool {
        if let previous,
           previous.status == record.status, previous.expectedBytes == record.expectedBytes,
           previous.digest == record.digest, previous.error == record.error,
           record.received >= previous.received,
           record.received - previous.received < Self.byteInterval, now - time < Self.timeInterval {
            return false
        }
        previous = record; time = now
        return true
    }
}

struct FileDownloadWriteOrder {
    private(set) var generation: UInt64 = 0
    private var scope: String?
    private(set) var downloadsRevision: UInt64 = 0, favoritesRevision: UInt64 = 0
    mutating func activate(scope nextScope: String, generation next: UInt64) throws {
        guard next >= generation else { throw CancellationError() }
        if next > generation { generation = next; scope = nil; downloadsRevision = 0; favoritesRevision = 0 }
        if let scope { guard scope == nextScope else { throw ClientError.authentication } }
        else { scope = nextScope }
    }
    mutating func savedDownloads(_ revision: UInt64) { downloadsRevision = revision }
    mutating func savedFavorites(_ revision: UInt64) { favoritesRevision = revision }
}

/// One serial writer, with both account/lifecycle and snapshot ordering fences.
actor FileDownloadPersistence {
    private var order = FileDownloadWriteOrder()
    func load(_ state: SecureState, generation: UInt64) throws -> ([DownloadRecord], [String: [String]]) {
        try order.activate(scope: state.scope, generation: generation)
        return (try state.load("downloads", as: [DownloadRecord].self) ?? [],
                try state.load("directory-favorites", as: [String: [String]].self) ?? [:])
    }
    func save(_ records: [DownloadRecord], state: SecureState, generation: UInt64, revision: UInt64) throws {
        try order.activate(scope: state.scope, generation: generation)
        guard revision > order.downloadsRevision else { return }
        try state.save(records, name: "downloads"); order.savedDownloads(revision)
    }
    func saveFavorites(_ favorites: [String: [String]], state: SecureState, generation: UInt64, revision: UInt64) throws {
        try order.activate(scope: state.scope, generation: generation)
        guard revision > order.favoritesRevision else { return }
        try state.save(favorites, name: "directory-favorites"); order.savedFavorites(revision)
    }
}

/// Held by a receiver or verifier off MainActor. A second lifecycle cannot
/// read or replace a file that a cancelled receiver is still closing.
final class FileDownloadDestination {
    let url: URL
    private let file: FileHandle
    private(set) var committed: UInt64
    init(url: URL, create: Bool) throws {
        self.url = url
        let flags = (create ? O_RDWR | O_CREAT : O_RDONLY) | O_NOFOLLOW | O_CLOEXEC
        let fd = Darwin.open(url.path, flags, 0o600)
        guard fd >= 0 else { throw ClientError.unavailable("本机下载文件不存在或不可读取，请重新下载。") }
        var info = stat()
        guard fstat(fd, &info) == 0, (info.st_mode & S_IFMT) == S_IFREG, info.st_uid == getuid(),
              flock(fd, LOCK_EX | LOCK_NB) == 0 else {
            Darwin.close(fd); throw ClientError.unavailable("本机下载文件仍在使用或不可读取，请稍后重试。")
        }
        file = FileHandle(fileDescriptor: fd, closeOnDealloc: true)
        committed = UInt64(info.st_size)
        if create {
            try FileManager.default.setAttributes([.protectionKey: FileProtectionType.complete, .posixPermissions: 0o600], ofItemAtPath: url.path)
            try file.seek(toOffset: committed)
        }
    }
    private var unsyncedBytes: UInt64 = 0
    deinit {
        if unsyncedBytes > 0 { try? file.synchronize() }
        try? file.close()
    }
    func append(_ bytes: Data, offset: UInt64, expected: UInt64) throws -> UInt64 {
        try Task.checkCancellation()
        guard offset == committed, committed <= expected, !bytes.isEmpty, bytes.count <= 256 * 1024,
              UInt64(bytes.count) <= expected - committed else { throw ClientError.protocolViolation("file chunk") }
        try file.write(contentsOf: bytes)
        committed += UInt64(bytes.count)
        unsyncedBytes += UInt64(bytes.count)
        if unsyncedBytes >= 4 * 1024 * 1024 || committed == expected {
            try file.synchronize()
            unsyncedBytes = 0
        }
        return committed
    }
    func verify(size: UInt64, digest: Data) throws {
        try Task.checkCancellation()
        if unsyncedBytes > 0 { try file.synchronize(); unsyncedBytes = 0 }
        guard size <= 5 << 30, digest.count == 32, committed == size else { throw ClientError.protocolViolation("file length") }
        try file.seek(toOffset: 0)
        var hash = SHA256(), count: UInt64 = 0
        while let bytes = try file.read(upToCount: 65536), !bytes.isEmpty {
            try Task.checkCancellation()
            guard UInt64(bytes.count) <= size - count else { throw ClientError.protocolViolation("file length changed") }
            hash.update(data: bytes); count += UInt64(bytes.count)
        }
        guard count == size, Data(hash.finalize()) == digest else { throw ClientError.protocolViolation("file SHA-256") }
        try Task.checkCancellation()
    }
    static func url(_ record: DownloadRecord, create: Bool = false, root: URL? = nil) throws -> URL {
        let filename = record.filename
        guard !filename.isEmpty, filename.utf8.count <= 1024, filename != ".", filename != "..",
              !filename.contains("/"), !filename.contains("\\"), !filename.contains("\0") else { throw ClientError.invalidResponse("download filename") }
        let parent = try root ?? FileManager.default.url(for: .applicationSupportDirectory, in: .userDomainMask, appropriateFor: nil, create: create)
            .appendingPathComponent("Downloads", isDirectory: true)
        let directory = parent.appendingPathComponent(record.id.uuidString, isDirectory: true)
        for location in [parent, directory] {
            if let attributes = try? FileManager.default.attributesOfItem(atPath: location.path) {
                guard attributes[.type] as? FileAttributeType == .typeDirectory else { throw ClientError.invalidResponse("download directory") }
            } else if create {
                try FileManager.default.createDirectory(at: location, withIntermediateDirectories: true,
                    attributes: [.posixPermissions: 0o700, .protectionKey: FileProtectionType.complete])
            }
        }
        if create {
            var location = parent, values = URLResourceValues(); values.isExcludedFromBackup = true
            try location.setResourceValues(values)
        }
        return directory.appendingPathComponent(filename)
    }
    static func verify(_ record: DownloadRecord, at url: URL) async throws {
        let task = Task.detached(priority: .utility) {
            let file = try FileDownloadDestination(url: url, create: false)
            try file.verify(size: record.expectedBytes, digest: record.digest)
        }
        try await withTaskCancellationHandler(operation: { try await task.value }, onCancel: { task.cancel() })
    }
    static func remove(_ record: DownloadRecord) async throws {
        let task = Task.detached(priority: .utility) {
            let url = try Self.url(record)
            guard FileManager.default.fileExists(atPath: url.path) else { return }
            let file = try FileDownloadDestination(url: url, create: false)
            try FileManager.default.removeItem(at: file.url)
        }
        try await withTaskCancellationHandler(operation: { try await task.value }, onCancel: { task.cancel() })
    }
}

enum FileDownloadRecovery {
    static func shouldRecoverAutomatically(_ record: DownloadRecord) -> Bool {
        record.status != "CANCELLED" && record.status != "COMPLETED" && record.digest.count == 32 &&
            record.expectedBytes <= 5 << 30 && record.received <= record.expectedBytes &&
            (record.status == "VERIFYING" || record.expectedBytes - record.received <= FileDownloadProgress.byteInterval)
    }
    static func confirmedLocally(_ record: DownloadRecord, url: URL) async throws -> DownloadRecord {
        guard record.status == "COMPLETED" else { throw ClientError.protocolViolation("unconfirmed local download") }
        try await FileDownloadDestination.verify(record, at: url)
        var result = record; result.received = record.expectedBytes; result.error = nil
        return result
    }
    static func completed(_ response: JSONValue, record: DownloadRecord, requester: UUID, url: URL) async throws -> DownloadRecord? {
        try FileTransferDescriptor.validateIdentity(response, record: record, requester: requester)
        switch response["file_operation"]["status"].string {
        case "PENDING", "PROCESSING": return nil
        case "SUCCEEDED": break
        default: throw ClientError.unavailable("文件任务已结束，不能恢复下载。")
        }
        _ = try FileTransferDescriptor.completed(response, record: record, requester: requester)
        try await FileDownloadDestination.verify(record, at: url)
        var result = record
        result.received = record.expectedBytes; result.status = "COMPLETED"; result.error = nil
        return result
    }
}
