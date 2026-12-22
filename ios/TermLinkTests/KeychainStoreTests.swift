// SPDX-License-Identifier: GPL-3.0-only
import XCTest
@testable import TermLink

final class KeychainStoreTests: XCTestCase {
    func testConcurrentInitializationReturnsOneStableKey() async throws {
        let store = KeychainStore(), account = "test-state-key:" + UUID().uuidString
        defer { try? store.remove(account) }
        let keys = try await withThrowingTaskGroup(of: Data.self) { group in
            for n in 0..<16 { group.addTask { try store.readOrInsert(account) { Data(repeating: UInt8(n), count: 32) } } }
            var results = Set<Data>()
            for try await key in group { results.insert(key) }
            return results
        }
        XCTAssertEqual(keys.count, 1)
        XCTAssertEqual(try store.read(account), keys.first)
    }
    func testSignedApplicationCanReadUpdateAndRemoveItsOwnKeychainItem() throws {
        let store = KeychainStore()
        let account = "test:" + UUID().uuidString
        defer { try? store.remove(account) }
        XCTAssertNil(try store.read(account))
        let first = Data("keychain-fixture-1".utf8)
        try store.write(first, account: account)
        XCTAssertEqual(try store.read(account), first)
        let updated = Data("keychain-fixture-2".utf8)
        try store.write(updated, account: account)
        XCTAssertEqual(try store.read(account), updated)
        try store.remove(account)
        XCTAssertNil(try store.read(account))
    }
}
