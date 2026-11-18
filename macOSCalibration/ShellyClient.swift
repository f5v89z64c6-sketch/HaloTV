import Foundation

struct ShellyDevice: Sendable {
    let id: String
    let model: String?
    let generation: Int?
    let authenticationEnabled: Bool?
    let componentID: Int
}

actor ShellyClient {
    private let baseURL: URL
    private let session: URLSession
    private let authenticationDelegate: ShellyAuthenticationDelegate

    private init(baseURL: URL, username: String, password: String) {
        self.baseURL = baseURL
        authenticationDelegate = ShellyAuthenticationDelegate(
            username: username,
            password: password
        )
        let configuration = URLSessionConfiguration.ephemeral
        configuration.timeoutIntervalForRequest = 3
        configuration.timeoutIntervalForResource = 5
        session = URLSession(
            configuration: configuration,
            delegate: authenticationDelegate,
            delegateQueue: nil
        )
    }

    static func connect(
        address: String,
        username: String,
        password: String
    ) async throws -> (ShellyClient, ShellyDevice) {
        let client = ShellyClient(
            baseURL: try makeBaseURL(address),
            username: username,
            password: password
        )
        let info = try await client.requestJSON(path: "/rpc/Shelly.GetDeviceInfo")
        let status = try await client.requestJSON(path: "/rpc/Shelly.GetStatus")

        guard let id = info["id"] as? String, !id.isEmpty else {
            throw ShellyError.invalidResponse("Shelly.GetDeviceInfo ne contient pas d’identifiant.")
        }
        guard let componentKey = status.keys.first(where: {
            $0.range(of: #"^rgbcct:\d+$"#, options: .regularExpression) != nil
        }), let componentID = Int(componentKey.split(separator: ":").last ?? "") else {
            throw ShellyError.invalidResponse("Aucun composant RGBCCT trouvé dans l’état Shelly.")
        }

        let device = ShellyDevice(
            id: id,
            model: info["model"] as? String,
            generation: info["gen"] as? Int,
            authenticationEnabled: info["auth_en"] as? Bool,
            componentID: componentID
        )
        return (client, device)
    }

    func setRGB(_ color: RGBColor, componentID: Int) async throws {
        let body: [String: Any] = [
            "id": componentID,
            "on": true,
            "mode": "rgb",
            "rgb": [color.red, color.green, color.blue],
            "brightness": 100,
            "transition_duration": 0.5
        ]
        _ = try await requestJSON(path: "/rpc/RGBCCT.Set", body: body)
    }

    private func requestJSON(
        path: String,
        body: [String: Any]? = nil
    ) async throws -> [String: Any] {
        var request = URLRequest(url: baseURL.appending(path: path))
        request.httpMethod = body == nil ? "GET" : "POST"
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        if let body {
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
            request.httpBody = try JSONSerialization.data(withJSONObject: body)
        }

        let data: Data
        let response: URLResponse
        do {
            (data, response) = try await session.data(for: request)
        } catch {
            throw ShellyError.network(error.localizedDescription)
        }
        guard let httpResponse = response as? HTTPURLResponse else {
            throw ShellyError.invalidResponse("Réponse HTTP Shelly absente.")
        }
        guard (200...299).contains(httpResponse.statusCode) else {
            let detail = String(data: data, encoding: .utf8) ?? ""
            if httpResponse.statusCode == 401 {
                throw ShellyError.network("HTTP 401 : vérifiez l’authentification Shelly.")
            }
            throw ShellyError.network(
                "HTTP \(httpResponse.statusCode) : \(detail.isEmpty ? "réponse Shelly invalide" : detail)"
            )
        }
        if data.isEmpty {
            return [:]
        }
        let responseObject: Any
        do {
            responseObject = try JSONSerialization.jsonObject(with: data, options: [.fragmentsAllowed])
        } catch {
            throw ShellyError.invalidResponse("Réponse JSON Shelly invalide.")
        }
        guard let json = responseObject as? [String: Any] else {
            if responseObject is NSNull {
                return [:]
            }
            throw ShellyError.invalidResponse("Réponse JSON Shelly invalide.")
        }
        if let rpcError = json["error"] as? [String: Any] {
            let code = rpcError["code"].map(String.init(describing:)) ?? "inconnu"
            let message = rpcError["message"] as? String ?? "erreur RPC"
            throw ShellyError.network("Erreur RPC Shelly \(code) : \(message)")
        }
        return json
    }

    private static func makeBaseURL(_ address: String) throws -> URL {
        let input = address.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !input.isEmpty else {
            throw ShellyError.invalidAddress("Saisissez l’adresse de l’ampoule.")
        }
        let normalized = input.contains("://") ? input : "http://\(input)"
        guard let components = URLComponents(string: normalized),
              components.scheme?.lowercased() == "http",
              let host = components.host,
              !host.isEmpty,
              components.user == nil,
              components.password == nil,
              components.query == nil,
              components.fragment == nil,
              components.path.isEmpty || components.path == "/",
              components.port.map({ (1...65535).contains($0) }) ?? true,
              let url = components.url else {
            throw ShellyError.invalidAddress(
                "Utilisez une adresse HTTP/IP, sans chemin, identifiants ni paramètres."
            )
        }
        return url
    }
}

private final class ShellyAuthenticationDelegate: NSObject, URLSessionTaskDelegate {
    private let credential: URLCredential?

    init(username: String, password: String) {
        credential = username.isEmpty && password.isEmpty
            ? nil
            : URLCredential(user: username, password: password, persistence: .forSession)
    }

    func urlSession(
        _ session: URLSession,
        task: URLSessionTask,
        didReceive challenge: URLAuthenticationChallenge,
        completionHandler: @escaping (URLSession.AuthChallengeDisposition, URLCredential?) -> Void
    ) {
        let method = challenge.protectionSpace.authenticationMethod
        guard let credential,
              method == NSURLAuthenticationMethodHTTPDigest ||
                method == NSURLAuthenticationMethodHTTPBasic else {
            completionHandler(.performDefaultHandling, nil)
            return
        }
        completionHandler(.useCredential, credential)
    }
}

enum ShellyError: LocalizedError {
    case invalidAddress(String)
    case invalidResponse(String)
    case network(String)

    var errorDescription: String? {
        switch self {
        case .invalidAddress(let message), .invalidResponse(let message), .network(let message):
            message
        }
    }
}
