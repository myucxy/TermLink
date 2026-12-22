// SPDX-License-Identifier: GPL-3.0-only
import CryptoKit
import XCTest
@testable import TermLink

final class FileDownloadRecoveryTests: XCTestCase {
    private var directory: URL!
    private let requester = UUID()
    override func setUpWithError() throws {
        directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString, isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
    }
    override func tearDownWithError() throws { try FileManager.default.removeItem(at: directory) }
    private func record(_ data: Data, received: UInt64? = nil) -> DownloadRecord {
        .init(id: UUID(), pcID: UUID(), operationID: UUID(), path: "/fixture/file", filename: "file.bin", directoryZIP: false,
              expectedBytes: UInt64(data.count), received: received ?? UInt64(data.count), status: "VERIFYING", digest: Data(SHA256.hash(data: data)))
    }
    private func response(_ record: DownloadRecord, status: String = "SUCCEEDED") -> JSONValue {
        .object(["file_operation": .object(["id": .string(record.operationID.uuidString), "pc_id": .string(record.pcID.uuidString),
            "requester_device_id": .string(requester.uuidString), "operation": .string("DOWNLOAD"), "path": .string(record.path), "status": .string(status)]),
            "transfer": .object(["protocol": .string("REALTIME_V2"), "transfer_id": .string(record.operationID.uuidString),
                "filename": .string(record.filename), "size_bytes": .number(Double(record.expectedBytes)), "sha256": .string(record.digest.base64URL), "directory_zip": .bool(false)])])
    }
    func testSucceededRecordRestoresFromDurableFileDespiteLaggingMetadata() async throws {
        let bytes = Data(repeating: 37, count: 65537), file = directory.appendingPathComponent("complete")
        try bytes.write(to: file)
        let saved = record(bytes, received: 0)
        let value = try await FileDownloadRecovery.completed(response(saved), record: saved, requester: requester, url: file)
        let completed = try XCTUnwrap(value)
        XCTAssertEqual(completed.status, "COMPLETED"); XCTAssertEqual(completed.received, UInt64(bytes.count)); XCTAssertNil(completed.error)
        XCTAssertThrowsError(try FileTransferDescriptor.prepared(response(saved), record: saved, requester: requester), "A succeeded operation must never take the file-socket path.")
    }
    func testSucceededOperationWithoutOptionalDescriptorStillRequiresSavedProofAndDiskBytes() async throws {
        let bytes = Data("legacy completed response".utf8), saved = record(bytes), file = directory.appendingPathComponent("legacy")
        try bytes.write(to: file)
        var legacy = response(saved).object; legacy.removeValue(forKey: "transfer")
        let completed = try await FileDownloadRecovery.completed(.object(legacy), record: saved, requester: requester, url: file)
        XCTAssertEqual(completed?.status, "COMPLETED")
        var missingProof = saved; missingProof.digest = Data()
        do { _ = try await FileDownloadRecovery.completed(.object(legacy), record: missingProof, requester: requester, url: file); XCTFail("A missing descriptor cannot establish new proof") } catch {}
        var contradictory = response(saved).object
        var descriptor = contradictory["transfer"]!.object; descriptor["size_bytes"] = .number(Double(bytes.count + 1)); contradictory["transfer"] = .object(descriptor)
        do { _ = try await FileDownloadRecovery.completed(.object(contradictory), record: saved, requester: requester, url: file); XCTFail("An explicit contradictory descriptor must fail") } catch {}
        try Data(repeating: 0, count: bytes.count).write(to: file)
        do { _ = try await FileDownloadRecovery.completed(.object(legacy), record: saved, requester: requester, url: file); XCTFail("Legacy response still needs local digest verification") } catch {}
    }
    func testExistingEmptyFileRestoresButMissingEmptyFileIsNeverCreated() async throws {
        let saved = record(Data()), file = directory.appendingPathComponent("empty"), missing = directory.appendingPathComponent("missing")
        try Data().write(to: file)
        let value = try await FileDownloadRecovery.completed(response(saved), record: saved, requester: requester, url: file)
        XCTAssertEqual(value?.status, "COMPLETED"); XCTAssertEqual(value?.received, 0)
        do { _ = try await FileDownloadRecovery.completed(response(saved), record: saved, requester: requester, url: missing); XCTFail("Missing empty file must fail") } catch {}
        XCTAssertFalse(FileManager.default.fileExists(atPath: missing.path))
    }
    func testMissingPartialAndSameLengthCorruptedFilesCannotRestore() async throws {
        let bytes = Data("trusted original content".utf8), saved = record(bytes), file = directory.appendingPathComponent("partial")
        for contents in [bytes.dropLast(), Data(repeating: 0, count: bytes.count), bytes + Data([0])] {
            try Data(contents).write(to: file)
            do { _ = try await FileDownloadRecovery.completed(response(saved), record: saved, requester: requester, url: file); XCTFail("Unverified content must fail") } catch {}
        }
        try FileManager.default.removeItem(at: file)
        do { _ = try await FileDownloadRecovery.completed(response(saved), record: saved, requester: requester, url: file); XCTFail("Missing file must fail") } catch {}
    }
    func testUnfinishedOrFailedServerTaskDoesNotRestoreOrCreateFile() async throws {
        let saved = record(Data()), file = directory.appendingPathComponent("not-created")
        for status in ["PENDING", "PROCESSING"] {
            let value = try await FileDownloadRecovery.completed(response(saved, status: status), record: saved, requester: requester, url: file)
            XCTAssertNil(value)
        }
        for status in ["FAILED", "CANCELLED", "EXPIRED", "UNKNOWN"] {
            do { _ = try await FileDownloadRecovery.completed(response(saved, status: status), record: saved, requester: requester, url: file); XCTFail(status) } catch {}
        }
        XCTAssertFalse(FileManager.default.fileExists(atPath: file.path))
    }
    func testRecoveryRequiresOriginalOperationPCRequesterPathAndSavedDigest() async throws {
        let bytes = Data("original".utf8), saved = record(bytes), file = directory.appendingPathComponent("original")
        try bytes.write(to: file)
        for (key, value) in ["id": JSONValue.string(UUID().uuidString), "pc_id": .string(UUID().uuidString),
                             "requester_device_id": .string(UUID().uuidString), "path": .string("/different"), "operation": .string("LIST")] {
            var changed = response(saved).object, task = changed["file_operation"]!.object
            task[key] = value; changed["file_operation"] = .object(task)
            do { _ = try await FileDownloadRecovery.completed(.object(changed), record: saved, requester: requester, url: file); XCTFail(key) } catch {}
        }
        for (key, value) in ["size_bytes": JSONValue.number(Double(bytes.count + 1)), "sha256": .string(Data(repeating: 7, count: 32).base64URL)] {
            var changed = response(saved).object, transfer = changed["transfer"]!.object
            transfer[key] = value; changed["transfer"] = .object(transfer)
            do { _ = try await FileDownloadRecovery.completed(.object(changed), record: saved, requester: requester, url: file); XCTFail(key) } catch {}
        }
        var unknown = saved; unknown.digest = Data()
        do { _ = try await FileDownloadRecovery.completed(response(saved), record: unknown, requester: requester, url: file); XCTFail("Server metadata alone cannot replace missing saved proof") } catch {}
    }
    func testDestinationResumesOnlyContiguousDurableChunksOffMainActor() async throws {
        let file = directory.appendingPathComponent("chunks")
        let chunks = [Data(repeating: 1, count: 256 * 1024), Data(repeating: 2, count: 17)]
        let bytes = chunks.reduce(into: Data()) { $0.append($1) }, digest = Data(SHA256.hash(data: chunks.reduce(into: Data()) { $0.append($1) }))
        try await Task.detached(priority: .utility) {
            XCTAssertFalse(Thread.isMainThread)
            do {
                let destination = try FileDownloadDestination(url: file, create: true)
                XCTAssertEqual(try destination.append(chunks[0], offset: 0, expected: UInt64(bytes.count)), UInt64(chunks[0].count))
                XCTAssertEqual(try Data(contentsOf: file), chunks[0])
                XCTAssertThrowsError(try destination.append(chunks[1], offset: 0, expected: UInt64(bytes.count)))
            }
            let resumed = try FileDownloadDestination(url: file, create: true)
            XCTAssertEqual(resumed.committed, UInt64(chunks[0].count))
            let next = try resumed.append(chunks[1], offset: resumed.committed, expected: UInt64(bytes.count))
            var ack = ProtoMessage(); ack.set(1, next)
            let payload = try ProtoMessage(FileTransferWire.payload(type: 4, body: ack).encoded())
            XCTAssertEqual(try ProtoMessage(payload.bytes(4)).uint(1), UInt64(bytes.count))
            try resumed.verify(size: UInt64(bytes.count), digest: digest)
            XCTAssertEqual(try Data(contentsOf: file), bytes)
        }.value
    }
    func testCancelledReceiverLockAndSymlinkCannotBeExportedByRecovery() async throws {
        let bytes = Data("file".utf8), saved = record(bytes), file = directory.appendingPathComponent("locked")
        try bytes.write(to: file)
        let destination = try FileDownloadDestination(url: file, create: true)
        do { _ = try await FileDownloadRecovery.completed(response(saved), record: saved, requester: requester, url: file); XCTFail("A still-closing receiver owns the file") } catch {}
        XCTAssertEqual(destination.committed, UInt64(bytes.count))
        let link = directory.appendingPathComponent("link")
        try FileManager.default.createSymbolicLink(at: link, withDestinationURL: file)
        do { _ = try await FileDownloadRecovery.completed(response(saved), record: saved, requester: requester, url: link); XCTFail("Symlink must not be followed") } catch {}
    }
    func testProgressCoalescesBytesAndTimeButPersistsEveryStateTransition() {
        var progress = FileDownloadProgress(), value = record(Data(repeating: 1, count: 3 << 20), received: 0)
        value.status = "DOWNLOADING"
        XCTAssertTrue(progress.shouldPublish(value, at: 0))
        var publications = 0
        for index in 1...32 {
            value.received = UInt64(index * 65536)
            if progress.shouldPublish(value, at: Double(index) / 1000) { publications += 1 }
        }
        XCTAssertEqual(publications, 2)
        XCTAssertTrue(progress.shouldPublish(value, at: 1), "Time threshold flushes unchanged-byte metadata too")
        for status in ["VERIFYING", "COMPLETED", "RESUMING", "CANCELLING", "CANCELLED"] {
            value.status = status; XCTAssertTrue(progress.shouldPublish(value, at: 1))
        }
    }
    func testOldCompletionCannotOverwriteCancellationRetryOrNewAccountLifecycle() {
        let id = UUID(); var authority = FileDownloadAuthority()
        let receiving = authority.begin(id), cancelling = authority.begin(id)
        XCTAssertFalse(authority.contains(receiving)); XCTAssertTrue(authority.contains(cancelling))
        let retrying = authority.begin(id)
        XCTAssertFalse(authority.contains(cancelling)); XCTAssertTrue(authority.contains(retrying))
        authority.reset()
        XCTAssertFalse(authority.contains(retrying)); let fresh = authority.begin(id); XCTAssertTrue(authority.contains(fresh))
    }
    func testConfirmedCompletedHistoryUsesOnlyLocalProofEvenWhenServerIsOffline() async throws {
        let scope = SecureState(scope: "completed-download-offline:" + UUID().uuidString), cache = FileDownloadPersistence()
        let bytes = Data("already confirmed download".utf8), file = directory.appendingPathComponent("completed")
        try bytes.write(to: file)
        var saved = record(bytes); saved.status = "COMPLETED"
        try await cache.save([saved], state: scope, generation: 1, revision: 1)
        let (history, _) = try await FileDownloadPersistence().load(scope, generation: 1)
        let restored = try XCTUnwrap(history.first)
        // This production entry point has no API/client dependency at all.
        let verified = try await FileDownloadRecovery.confirmedLocally(restored, url: file)
        XCTAssertEqual(verified.status, "COMPLETED"); XCTAssertEqual(verified.digest, saved.digest)
        XCTAssertFalse(FileDownloadRecovery.shouldRecoverAutomatically(restored))
        try FileManager.default.removeItem(at: file)
        do { _ = try await FileDownloadRecovery.confirmedLocally(restored, url: file); XCTFail("Missing file cannot export") } catch {}
        let (stillCompleted, _) = try await FileDownloadPersistence().load(scope, generation: 1)
        XCTAssertEqual(stillCompleted.first?.status, "COMPLETED", "A local verification failure never erases a previously confirmed completion")
        try bytes.write(to: file)
        let retry = try await FileDownloadRecovery.confirmedLocally(restored, url: file)
        XCTAssertEqual(retry.status, "COMPLETED")
    }
    func testAutomaticRecoveryOnlyQueriesNearFinishedRecordsWithSavedProof() {
        var value = record(Data(repeating: 1, count: 3 << 20), received: 0)
        value.status = "DOWNLOADING"
        XCTAssertFalse(FileDownloadRecovery.shouldRecoverAutomatically(value))
        value.received = UInt64(2 << 20)
        XCTAssertTrue(FileDownloadRecovery.shouldRecoverAutomatically(value))
        value.digest = Data(); XCTAssertFalse(FileDownloadRecovery.shouldRecoverAutomatically(value))
        value = record(Data()); XCTAssertTrue(FileDownloadRecovery.shouldRecoverAutomatically(value))
        value.status = "CANCELLED"; XCTAssertFalse(FileDownloadRecovery.shouldRecoverAutomatically(value))
    }
    func testPersistenceRejectsStaleProgressAndRetiredAccountWrites() async throws {
        let cache = FileDownloadPersistence(), first = SecureState(scope: "download-test:" + UUID().uuidString), second = SecureState(scope: "download-test:" + UUID().uuidString)
        var value = record(Data("data".utf8)); value.status = "DOWNLOADING"
        _ = try await cache.load(first, generation: 1)
        try await cache.save([value], state: first, generation: 1, revision: 1)
        value.status = "CANCELLED"
        try await cache.save([value], state: first, generation: 1, revision: 3)
        var old = value; old.status = "DOWNLOADING"
        try await cache.save([old], state: first, generation: 1, revision: 2)
        let (saved, _) = try await cache.load(first, generation: 1)
        XCTAssertEqual(saved.first?.status, "CANCELLED")
        do { try await cache.save([old], state: second, generation: 1, revision: 4); XCTFail("Different account cannot reuse an active lifecycle") } catch {}
        _ = try await cache.load(second, generation: 2)
        do { try await cache.save([old], state: first, generation: 1, revision: 99); XCTFail("Retired lifecycle must not write") } catch is CancellationError {}
        let (empty, _) = try await cache.load(second, generation: 2)
        XCTAssertTrue(empty.isEmpty)
        try await cache.saveFavorites(["pc": ["/directory"]], state: second, generation: 2, revision: 1)
        let (records, favorites) = try await cache.load(second, generation: 2)
        XCTAssertTrue(records.isEmpty); XCTAssertEqual(favorites, ["pc": ["/directory"]])
    }
}
