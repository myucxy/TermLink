// SPDX-License-Identifier: GPL-3.0-only
import CryptoKit
import Foundation

struct APIError: LocalizedError, Sendable {
    let status: Int, code: String, traceID: String
    var errorDescription: String? { "HTTP \(status) · \(code)" + (traceID.isEmpty ? "" : " · \(traceID)") }
}
final class NoRedirectDelegate: NSObject, URLSessionTaskDelegate, @unchecked Sendable {
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse, newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) { completionHandler(nil) }
}
private final class BoundedDataDelegate: NSObject, URLSessionDataDelegate, @unchecked Sendable {
    private let lock = NSLock()
    private let maximum: Int
    private var buffer = Data()
    private var response: HTTPURLResponse?
    private var overflow = false
    private var continuation: CheckedContinuation<(Data, HTTPURLResponse), Error>?
    init(maximum: Int) { self.maximum = maximum }
    func run(on session: URLSession, request: URLRequest) async throws -> (Data, HTTPURLResponse) {
        let task = session.dataTask(with: request)
        return try await withTaskCancellationHandler(operation: {
            try await withCheckedThrowingContinuation { cont in
                lock.lock(); self.continuation = cont; lock.unlock()
                task.delegate = self
                task.resume()
            }
        }, onCancel: { task.cancel() })
    }
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse, newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) { completionHandler(nil) }
    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive response: URLResponse, completionHandler: @escaping (URLSession.ResponseDisposition) -> Void) {
        guard let http = response as? HTTPURLResponse else {
            finish(.failure(ClientError.invalidResponse("HTTP"))); completionHandler(.cancel); return
        }
        if http.expectedContentLength > Int64(maximum) {
            lock.lock(); overflow = true; lock.unlock()
            completionHandler(.cancel); return
        }
        lock.lock(); self.response = http
        if http.expectedContentLength > 0 && http.expectedContentLength <= Int64(maximum) { buffer.reserveCapacity(Int(http.expectedContentLength)) }
        lock.unlock()
        completionHandler(.allow)
    }
    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive data: Data) {
        lock.lock()
        let tooLarge = buffer.count + data.count > maximum
        if tooLarge { overflow = true } else { buffer.append(data) }
        lock.unlock()
        if tooLarge { dataTask.cancel() }
    }
    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        lock.lock()
        let didOverflow = overflow, resp = response, data = buffer
        lock.unlock()
        if didOverflow { finish(.failure(ClientError.limitExceeded)); return }
        if let error { finish(.failure(error)); return }
        guard let resp else { finish(.failure(ClientError.invalidResponse("HTTP"))); return }
        finish(.success((data, resp)))
    }
    private func finish(_ result: Result<(Data, HTTPURLResponse), Error>) {
        lock.lock(); let cont = continuation; continuation = nil; lock.unlock()
        cont?.resume(with: result)
    }
}
actor APIClient {
    let root: URL
    let identity: DeviceIdentity
    let tokens: TokenStore
    private let delegate = NoRedirectDelegate()
    private lazy var session: URLSession = {
        let config = URLSessionConfiguration.ephemeral
        config.httpCookieStorage = nil; config.urlCache = nil; config.timeoutIntervalForRequest = 30
        return URLSession(configuration: config, delegate: delegate, delegateQueue: nil)
    }()
    init(root: URL, identity: DeviceIdentity, tokens: TokenStore) { self.root = root; self.identity = identity; self.tokens = tokens }
    func close() { session.invalidateAndCancel() }
    static func boundedData(for request: URLRequest, maximum: Int, on session: URLSession? = nil) async throws -> (Data, HTTPURLResponse) {
        if let session {
            return try await BoundedDataDelegate(maximum: maximum).run(on: session, request: request)
        }
        let config = URLSessionConfiguration.ephemeral
        config.httpCookieStorage = nil; config.urlCache = nil; config.timeoutIntervalForRequest = 30
        let owned = URLSession(configuration: config)
        defer { owned.invalidateAndCancel() }
        return try await BoundedDataDelegate(maximum: maximum).run(on: owned, request: request)
    }
    static func origin(_ value: String) throws -> URL {
        guard var c = URLComponents(string: value.trimmingCharacters(in: .whitespacesAndNewlines)), c.scheme == "https", c.host != nil,
              c.user == nil, c.password == nil, c.query == nil, c.fragment == nil, c.path.isEmpty || c.path == "/" else { throw ClientError.invalidURL }
        c.path = ""; guard let url = c.url else { throw ClientError.invalidURL }; return url
    }
    static func publicJSON(_ url: URL) async throws -> JSONValue {
        guard url.scheme == "https", url.user == nil, url.password == nil else { throw ClientError.invalidURL }
        let (data, http) = try await boundedData(for: URLRequest(url: url), maximum: 65536)
        guard http.statusCode == 200 else { throw ClientError.unavailable("无法读取客户端配置。") }
        return try .decode(data, maximum: 65536)
    }
    func signedRequest(path: String, method: String, body: Data = Data(), idempotency: UUID? = nil, proof: Bool = true, token: String? = nil) async throws -> URLRequest {
        guard path.hasPrefix("/"), !path.hasPrefix("//"), !path.contains("#"), let url = URL(string: root.absoluteString + path), url.host == root.host else { throw ClientError.invalidURL }
        var request = URLRequest(url: url); request.httpMethod = method
        request.setValue("Bearer \(try await tokenValue(token))", forHTTPHeaderField: "Authorization")
        if method != "GET" { request.httpBody = body; request.setValue("application/json", forHTTPHeaderField: "Content-Type") }
        if let idempotency { request.setValue(idempotency.uuidString.lowercased(), forHTTPHeaderField: "Idempotency-Key") }
        if proof {
            let timestamp = String(Int64(Date().timeIntervalSince1970 * 1000)), nonce = try SessionCrypto.random(16).base64URL
            let canonical = ["TERMLINK-DEVICE-PROOF-V1",method,path,timestamp,nonce,Data(SHA256.hash(data: body)).hex].joined(separator: "\n")
            request.setValue(identity.id.uuidString.lowercased(), forHTTPHeaderField: "X-TermLink-Device")
            request.setValue(timestamp, forHTTPHeaderField: "X-TermLink-Timestamp")
            request.setValue(nonce, forHTTPHeaderField: "X-TermLink-Nonce")
            request.setValue(try identity.sign(Data(canonical.utf8)).base64URL, forHTTPHeaderField: "X-TermLink-Signature")
        }
        if method == "GET", path == "/v1/pcs" {
            request.setValue("powershell-7-enhanced", forHTTPHeaderField: "X-TermLink-PC-Command-Capabilities")
            request.setValue("posix-shells-v1", forHTTPHeaderField: "X-TermLink-PC-Shell-Capabilities")
        }
        return request
    }
    private func tokenValue(_ value: String?) async throws -> String { if let value { return value }; return try await tokens.accessToken() }
    func request(_ path: String, method: String = "GET", body: JSONValue = .null, idempotency: UUID? = nil, proof: Bool = true) async throws -> JSONValue {
        let data = body == .null ? Data() : try body.data()
        for attempt in 0..<2 {
            let token = try await tokens.accessToken()
            let request = try await signedRequest(path: path, method: method, body: data, idempotency: idempotency, proof: proof, token: token)
            let (raw, http) = try await Self.boundedData(for: request, maximum: 1_048_575, on: session)
            if http.statusCode == 401 && attempt == 0 { try await tokens.refresh(rejected: token); continue }
            let value = raw.isEmpty ? JSONValue.null : (try? JSONValue.decode(raw)) ?? .null
            guard (200..<300).contains(http.statusCode) else { throw APIError(status: http.statusCode, code: value["error"]["code"].string.isEmpty ? "HTTP_\(http.statusCode)" : value["error"]["code"].string, traceID: value["error"]["trace_id"].string) }
            if !raw.isEmpty && value == .null { throw ClientError.invalidResponse("JSON") }
            return value
        }
        throw ClientError.authentication
    }
    func register(name: String) async throws -> JSONValue {
        let type = "IOS", id = identity.id.uuidString.lowercased(), signing = try identity.publicSigning.base64URL, exchange = try identity.publicExchange.base64URL
        let keyID = "device-key-\(id)", timestamp = Int64(Date().timeIntervalSince1970 * 1000), nonce = try SessionCrypto.random(16).base64URL
        let canonical = ["TERMLINK-DEVICE-REGISTER-V1",id,type,name,signing,exchange,keyID,String(timestamp),nonce].joined(separator: "\n")
        return try await request("/v1/devices/register", method: "POST", body: .object([
            "id": .string(id), "type": .string(type), "name": .string(name), "signing_public_key": .string(signing), "exchange_public_key": .string(exchange),
            "key_id": .string(keyID), "timestamp_ms": .number(Double(timestamp)), "nonce": .string(nonce), "signature": .string(try identity.sign(Data(canonical.utf8)).base64URL)
        ]), proof: false)
    }
}
