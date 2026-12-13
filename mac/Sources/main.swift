// foqs. diktat za Mac
// Ikona v menijski vrstici in bliznjica. Pritisnes, govoris, pritisnes: besedilo se vpise tja, kjer je kurzor.
// Ista prijava in isti streznik kot Android aplikacija. Zvoka in besedila ne shranjujemo nikamor.

import Cocoa
import AVFoundation
import Carbon.HIToolbox
import ApplicationServices

enum K {
    static let base = "https://cgnihdlprjqpawvpznsw.supabase.co"
    // Javni (anon) kljuc, enak kot v Android aplikaciji. Dostop omejujejo pravila na strezniku.
    static let anon = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6ImNnbmloZGxwcmpxcGF3dnB6bnN3Iiwicm9sZSI6ImFub24iLCJpYXQiOjE3ODU3ODAwODAsImV4cCI6MjEwMTM1NjA4MH0.HQgn-5op-0BYAMllyE3rbhwlLPILxvl1OVnqXau_33g"
    static let model = "stt-rt-v6"
    static let teal = NSColor(srgbRed: 0x46 / 255.0, green: 0xBE / 255.0, blue: 0xC5 / 255.0, alpha: 1)
    static let ink = NSColor(srgbRed: 0x23 / 255.0, green: 0x1F / 255.0, blue: 0x20 / 255.0, alpha: 0.97)
}

// MARK: - Racun

final class Account {
    static let shared = Account()
    private let d = UserDefaults.standard
    private var tempKey = ""
    private var tempHost = ""
    private var tempUntil = Date.distantPast

    var email: String { return d.string(forKey: "email") ?? "" }
    var loggedIn: Bool { return !(d.string(forKey: "refresh") ?? "").isEmpty }

    private func post(_ url: String, bearer: String?, body: [String: Any], done: @escaping (Int, [String: Any]) -> Void) {
        guard let u = URL(string: url) else {
            done(0, [:])
            return
        }
        var r = URLRequest(url: u)
        r.httpMethod = "POST"
        r.timeoutInterval = 14
        r.setValue("application/json", forHTTPHeaderField: "Content-Type")
        r.setValue(K.anon, forHTTPHeaderField: "apikey")
        if let b = bearer {
            r.setValue("Bearer " + b, forHTTPHeaderField: "Authorization")
        }
        r.httpBody = try? JSONSerialization.data(withJSONObject: body)
        let task = URLSession.shared.dataTask(with: r) { data, resp, _ in
            let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
            var o: [String: Any] = [:]
            if let data = data, let any = try? JSONSerialization.jsonObject(with: data), let j = any as? [String: Any] {
                o = j
            }
            DispatchQueue.main.async {
                done(code, o)
            }
        }
        task.resume()
    }

    func signIn(email: String, password: String, done: @escaping (Bool, String) -> Void) {
        let body: [String: Any] = ["email": email, "password": password]
        post(K.base + "/auth/v1/token?grant_type=password", bearer: nil, body: body) { code, o in
            let access = (o["access_token"] as? String) ?? ""
            if code >= 200 && code < 300 && !access.isEmpty {
                self.save(o, email: email)
                done(true, "")
            } else if code == 0 {
                done(false, "Ni povezave. Preveri internet.")
            } else {
                done(false, self.explain(o, code))
            }
        }
    }

    private func explain(_ o: [String: Any], _ code: Int) -> String {
        let ec = (o["error_code"] as? String) ?? (o["error"] as? String) ?? ""
        let msg = (o["msg"] as? String) ?? (o["error_description"] as? String) ?? ""
        if ec == "invalid_credentials" || msg.lowercased().contains("invalid login") {
            return "Napačen e-naslov ali geslo."
        }
        if code == 429 {
            return "Preveč poskusov. Počakaj minuto."
        }
        return "Ni šlo (koda \(code))."
    }

    private func save(_ o: [String: Any], email: String) {
        let exp = (o["expires_in"] as? Double) ?? 3600
        d.set((o["access_token"] as? String) ?? "", forKey: "access")
        d.set((o["refresh_token"] as? String) ?? "", forKey: "refresh")
        d.set(Date().timeIntervalSince1970 + exp, forKey: "expires")
        let user = o["user"] as? [String: Any]
        d.set((user?["email"] as? String) ?? email, forKey: "email")
    }

    func signOut() {
        for k in ["access", "refresh", "expires", "email"] {
            d.removeObject(forKey: k)
        }
        tempKey = ""
        tempUntil = Date.distantPast
    }

    private func token(_ done: @escaping (String?) -> Void) {
        let access = d.string(forKey: "access") ?? ""
        if !access.isEmpty && d.double(forKey: "expires") - 60 > Date().timeIntervalSince1970 {
            done(access)
            return
        }
        let refresh = d.string(forKey: "refresh") ?? ""
        if refresh.isEmpty {
            done(nil)
            return
        }
        let body: [String: Any] = ["refresh_token": refresh]
        post(K.base + "/auth/v1/token?grant_type=refresh_token", bearer: nil, body: body) { code, o in
            let a = (o["access_token"] as? String) ?? ""
            if code >= 200 && code < 300 && !a.isEmpty {
                self.save(o, email: self.email)
                done(a)
            } else {
                if code == 400 || code == 401 {
                    self.signOut()
                }
                done(nil)
            }
        }
    }

    func call(_ body: [String: Any], done: @escaping (Int, [String: Any]) -> Void) {
        token { t in
            guard let t = t else {
                done(0, [:])
                return
            }
            self.post(K.base + "/functions/v1/diktat", bearer: t, body: body, done: done)
        }
    }

    /** Zacasen Soniox kljuc. Samo v pomnilniku. Vrne (kljuc, streznik, napaka). */
    func sonioxKey(_ done: @escaping (String, String, String) -> Void) {
        if !tempKey.isEmpty && tempUntil.timeIntervalSinceNow > 120 {
            done(tempKey, tempHost, "")
            return
        }
        if !loggedIn {
            done("", "", "Najprej se prijavi")
            return
        }
        let body: [String: Any] = ["action": "key"]
        call(body) { code, o in
            let k = (o["api_key"] as? String) ?? ""
            if code == 200 && !k.isEmpty {
                self.tempKey = k
                self.tempHost = (o["host"] as? String) ?? "stt-rt.soniox.com"
                var until = Date().addingTimeInterval(50 * 60)
                if let s = o["expires_at"] as? String {
                    let f1 = ISO8601DateFormatter()
                    f1.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
                    let f2 = ISO8601DateFormatter()
                    if let dt = f1.date(from: s) {
                        until = dt
                    } else if let dt = f2.date(from: s) {
                        until = dt
                    }
                }
                self.tempUntil = until
                done(k, self.tempHost, "")
            } else {
                var msg = (o["message"] as? String) ?? "Strežnik je zavrnil zahtevo (\(code))"
                if code == 0 {
                    msg = self.loggedIn ? "Ni povezave s strežnikom" : "Prijava je potekla"
                }
                done("", "", msg)
            }
        }
    }

    /** Strezniku sporoci samo sekunde govora. Ce ne gre, jih poslje naslednjic. */
    func report(_ seconds: Double) {
        if !loggedIn {
            return
        }
        let total = seconds + d.double(forKey: "pendingSec")
        if total <= 0 {
            return
        }
        let send = min(total, 3600)
        let body: [String: Any] = ["action": "usage", "seconds": send]
        call(body) { code, _ in
            self.d.set(code == 200 ? total - send : total, forKey: "pendingSec")
        }
    }

    func restyle(_ text: String, style: String, done: @escaping (String?) -> Void) {
        let body: [String: Any] = ["action": "style", "style": style, "text": text]
        call(body) { code, o in
            let out = ((o["text"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            done(code == 200 && !out.isEmpty ? out : nil)
        }
    }
}

// MARK: - Narek

final class Dictation: NSObject, URLSessionWebSocketDelegate {
    enum State {
        case idle
        case listening
        case finishing
    }

    private(set) var state: State = .idle
    var liveText = ""
    var onChange: (() -> Void)?
    var onResult: ((String) -> Void)?
    var onFail: ((String) -> Void)?

    private let engine = AVAudioEngine()
    private var converter: AVAudioConverter?
    private let outFormat = AVAudioFormat(commonFormat: .pcmFormatInt16, sampleRate: 16000, channels: 1, interleaved: true)!
    private var ws: URLSessionWebSocketTask?
    private var urlSession: URLSession?
    private var wsOpen = false
    private var pending: [Data] = []
    private var endRequested = false
    private var endSent = false
    private var finalText = ""
    private var partial = ""
    private var gen = 0
    private var startedAt = Date()
    private var stoppedAt: Date?
    private var tapOn = false

    func toggle() {
        switch state {
        case .idle:
            start()
        case .listening:
            stop()
        case .finishing:
            break
        }
    }

    func start() {
        if state != .idle {
            return
        }
        let auth = AVCaptureDevice.authorizationStatus(for: .audio)
        if auth == .notDetermined {
            AVCaptureDevice.requestAccess(for: .audio) { ok in
                DispatchQueue.main.async {
                    if ok {
                        self.start()
                    } else {
                        self.onFail?("Mikrofon ni dovoljen")
                    }
                }
            }
            return
        }
        if auth != .authorized {
            onFail?("Mikrofon ni dovoljen. Vklopi ga: Nastavitve sistema - Zasebnost in varnost - Mikrofon.")
            return
        }
        if !Account.shared.loggedIn {
            onFail?("Najprej se prijavi (ikona v menijski vrstici)")
            return
        }

        gen += 1
        let g = gen
        wsOpen = false
        pending = []
        endRequested = false
        endSent = false
        finalText = ""
        partial = ""
        liveText = ""
        startedAt = Date()
        stoppedAt = nil

        let input = engine.inputNode
        let inFormat = input.outputFormat(forBus: 0)
        guard inFormat.sampleRate > 0, let conv = AVAudioConverter(from: inFormat, to: outFormat) else {
            onFail?("Mikrofona ni mogoče odpreti")
            return
        }
        converter = conv
        input.removeTap(onBus: 0)
        input.installTap(onBus: 0, bufferSize: 4096, format: inFormat) { [weak self] buf, _ in
            self?.feed(buf, g)
        }
        tapOn = true
        do {
            engine.prepare()
            try engine.start()
        } catch {
            stopAudio()
            onFail?("Mikrofona ni mogoče odpreti")
            return
        }
        state = .listening
        onChange?()

        Account.shared.sonioxKey { key, host, err in
            if g != self.gen || self.state == .idle {
                return
            }
            if key.isEmpty {
                self.fail(err)
                return
            }
            guard let url = URL(string: "wss://" + host + "/transcribe-websocket") else {
                self.fail("Napaka naslova strežnika")
                return
            }
            var req = URLRequest(url: url)
            req.setValue("Bearer " + key, forHTTPHeaderField: "Authorization")
            let s = URLSession(configuration: .default, delegate: self, delegateQueue: OperationQueue.main)
            self.urlSession = s
            let t = s.webSocketTask(with: req)
            self.ws = t
            t.resume()
            self.receive(t, g)
        }
    }

    /** Zvok iz mikrofona pretvori v 16 kHz mono in ga poslje naprej. Tece na zvocni niti. */
    private func feed(_ buf: AVAudioPCMBuffer, _ g: Int) {
        guard let conv = converter else {
            return
        }
        let ratio = 16000.0 / buf.format.sampleRate
        let cap = AVAudioFrameCount(Double(buf.frameLength) * ratio) + 64
        guard let out = AVAudioPCMBuffer(pcmFormat: outFormat, frameCapacity: cap) else {
            return
        }
        var fed = false
        var err: NSError?
        _ = conv.convert(to: out, error: &err) { _, status in
            if fed {
                status.pointee = .noDataNow
                return nil
            }
            fed = true
            status.pointee = .haveData
            return buf
        }
        let n = Int(out.frameLength)
        guard n > 0, let ch = out.int16ChannelData else {
            return
        }
        let data = Data(bytes: ch[0], count: n * 2)
        DispatchQueue.main.async {
            if g != self.gen || self.endRequested || self.state == .idle {
                return
            }
            if self.wsOpen, let t = self.ws {
                t.send(.data(data)) { _ in }
            } else {
                self.pending.append(data)
            }
        }
    }

    private func stopAudio() {
        if tapOn {
            engine.inputNode.removeTap(onBus: 0)
            tapOn = false
        }
        if engine.isRunning {
            engine.stop()
        }
    }

    func stop() {
        if state != .listening {
            return
        }
        state = .finishing
        stoppedAt = Date()
        onChange?()
        let g = gen
        // kratek zamik, da zadnja beseda se pride skozi
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.25) {
            if g != self.gen || self.state != .finishing {
                return
            }
            self.stopAudio()
            self.endRequested = true
            if self.wsOpen, let t = self.ws, !self.endSent {
                self.endSent = true
                t.send(.string("")) { _ in }
            }
        }
        DispatchQueue.main.asyncAfter(deadline: .now() + 6.5) {
            if g == self.gen && self.state == .finishing {
                self.deliver()
            }
        }
    }

    private func receive(_ t: URLSessionWebSocketTask, _ g: Int) {
        t.receive { [weak self] result in
            DispatchQueue.main.async {
                guard let s = self else {
                    return
                }
                if g != s.gen || s.ws !== t {
                    return
                }
                switch result {
                case .failure:
                    return
                case .success(let m):
                    if case .string(let text) = m {
                        s.handle(text)
                    }
                    if s.ws === t {
                        s.receive(t, g)
                    }
                }
            }
        }
    }

    private func handle(_ text: String) {
        guard let d = text.data(using: .utf8), let any = try? JSONSerialization.jsonObject(with: d), let o = any as? [String: Any] else {
            return
        }
        if o["error_code"] != nil {
            let code = (o["error_code"] as? Int) ?? 0
            fail(code == 429 ? "Preveč zahtev, poskusi čez minuto" : "Napaka pri prepisu (\(code))")
            return
        }
        if let tokens = o["tokens"] as? [[String: Any]] {
            var np = ""
            for t in tokens {
                let tx = (t["text"] as? String) ?? ""
                if tx.isEmpty || (tx.hasPrefix("<") && tx.hasSuffix(">")) {
                    continue
                }
                if (t["is_final"] as? Bool) == true {
                    finalText += tx
                } else {
                    np += tx
                }
            }
            partial = np
            liveText = finalText + partial
            onChange?()
        }
        if (o["finished"] as? Bool) == true {
            deliver()
        }
    }

    func urlSession(_ session: URLSession, webSocketTask: URLSessionWebSocketTask, didOpenWithProtocol `protocol`: String?) {
        if webSocketTask !== ws {
            return
        }
        let cfg: [String: Any] = [
            "model": K.model,
            "audio_format": "pcm_s16le",
            "sample_rate": 16000,
            "num_channels": 1,
            "language_hints": ["sl", "en"]
        ]
        if let d = try? JSONSerialization.data(withJSONObject: cfg), let s = String(data: d, encoding: .utf8) {
            webSocketTask.send(.string(s)) { _ in }
        }
        for c in pending {
            webSocketTask.send(.data(c)) { _ in }
        }
        pending = []
        wsOpen = true
        if endRequested && !endSent {
            endSent = true
            webSocketTask.send(.string("")) { _ in }
        }
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        if task !== ws || state == .idle {
            return
        }
        if error != nil && finalText.isEmpty && partial.isEmpty {
            fail("Ni povezave. Poskusi znova.")
            return
        }
        deliver()
    }

    private func finish() -> Double {
        stopAudio()
        let t = ws
        ws = nil
        wsOpen = false
        t?.cancel(with: .normalClosure, reason: nil)
        urlSession?.finishTasksAndInvalidate()
        urlSession = nil
        let end = stoppedAt ?? Date()
        let secs = max(0, end.timeIntervalSince(startedAt))
        gen += 1
        state = .idle
        return secs
    }

    /** Prekine narek brez vpisa (npr. prekratek pritisk v nacinu Drzi). */
    func cancel() {
        if state == .idle {
            return
        }
        _ = finish()
        onChange?()
    }

    private func deliver() {
        if state == .idle {
            return
        }
        let text = (finalText + partial).trimmingCharacters(in: .whitespacesAndNewlines)
        let secs = finish()
        Account.shared.report(secs)
        onChange?()
        onResult?(text)
    }

    private func fail(_ msg: String) {
        if state == .idle {
            return
        }
        _ = finish()
        onChange?()
        onFail?(msg)
    }
}

// MARK: - Trak na dnu zaslona

final class Hud {
    private let panel: NSPanel
    private let dot = NSView(frame: NSRect(x: 18, y: 26, width: 12, height: 12))
    private let label = NSTextField(labelWithString: "")
    private let sub = NSTextField(labelWithString: "")
    private var hideWork: DispatchWorkItem?
    private let w: CGFloat = 440
    private let h: CGFloat = 64

    init() {
        panel = NSPanel(contentRect: NSRect(x: 0, y: 0, width: 440, height: 64), styleMask: [.borderless, .nonactivatingPanel], backing: .buffered, defer: false)
        panel.isOpaque = false
        panel.backgroundColor = NSColor.clear
        panel.level = .statusBar
        panel.hasShadow = true
        panel.ignoresMouseEvents = true
        panel.hidesOnDeactivate = false
        panel.collectionBehavior = [.canJoinAllSpaces, .fullScreenAuxiliary, .stationary]

        let bg = NSView(frame: NSRect(x: 0, y: 0, width: w, height: h))
        bg.wantsLayer = true
        bg.layer?.backgroundColor = K.ink.cgColor
        bg.layer?.cornerRadius = 18
        bg.layer?.borderWidth = 1
        bg.layer?.borderColor = NSColor(white: 1, alpha: 0.14).cgColor

        dot.wantsLayer = true
        dot.layer?.cornerRadius = 6

        label.frame = NSRect(x: 40, y: 34, width: w - 58, height: 20)
        label.font = NSFont.systemFont(ofSize: 13, weight: .semibold)
        label.textColor = NSColor.white
        label.lineBreakMode = .byTruncatingTail

        sub.frame = NSRect(x: 40, y: 11, width: w - 58, height: 18)
        sub.font = NSFont.systemFont(ofSize: 12)
        sub.textColor = NSColor(white: 1, alpha: 0.62)
        sub.lineBreakMode = .byTruncatingHead

        bg.addSubview(dot)
        bg.addSubview(label)
        bg.addSubview(sub)
        panel.contentView = bg
    }

    func show(_ title: String, _ text: String, color: NSColor, autoHide: Double) {
        hideWork?.cancel()
        hideWork = nil
        label.stringValue = title
        sub.stringValue = text
        dot.layer?.backgroundColor = color.cgColor
        if let s = NSScreen.main ?? NSScreen.screens.first {
            let f = s.visibleFrame
            panel.setFrameOrigin(NSPoint(x: f.midX - w / 2, y: f.minY + 80))
        }
        panel.orderFrontRegardless()
        if autoHide > 0 {
            let work = DispatchWorkItem { [weak self] in
                self?.panel.orderOut(nil)
            }
            hideWork = work
            DispatchQueue.main.asyncAfter(deadline: .now() + autoHide, execute: work)
        }
    }

    func hide() {
        hideWork?.cancel()
        hideWork = nil
        panel.orderOut(nil)
    }
}

// MARK: - Prijava

final class LoginWindow: NSObject {
    private var window: NSWindow?
    private let email = NSTextField(frame: NSRect(x: 30, y: 150, width: 320, height: 26))
    private let pass = NSSecureTextField(frame: NSRect(x: 30, y: 92, width: 320, height: 26))
    private let status = NSTextField(labelWithString: "")
    private let button = NSButton(frame: NSRect(x: 30, y: 24, width: 320, height: 34))
    var onDone: (() -> Void)?

    private func caption(_ s: String, _ y: CGFloat) -> NSTextField {
        let t = NSTextField(labelWithString: s)
        t.frame = NSRect(x: 30, y: y, width: 320, height: 16)
        t.font = NSFont.systemFont(ofSize: 11.5)
        t.textColor = NSColor.secondaryLabelColor
        return t
    }

    private func build() {
        let w = NSWindow(contentRect: NSRect(x: 0, y: 0, width: 380, height: 262), styleMask: [.titled, .closable], backing: .buffered, defer: false)
        w.title = "foqs. diktat"
        w.isReleasedWhenClosed = false
        let v = NSView(frame: NSRect(x: 0, y: 0, width: 380, height: 262))

        let title = NSTextField(labelWithString: "Prijava v foqs. račun")
        title.frame = NSRect(x: 30, y: 214, width: 320, height: 24)
        title.font = NSFont.systemFont(ofSize: 17, weight: .semibold)
        v.addSubview(title)

        v.addSubview(caption("E-naslov", 180))
        email.placeholderString = "ime@primer.si"
        v.addSubview(email)

        v.addSubview(caption("Geslo", 122))
        v.addSubview(pass)

        status.frame = NSRect(x: 30, y: 64, width: 320, height: 18)
        status.font = NSFont.systemFont(ofSize: 12)
        status.textColor = NSColor.systemRed
        v.addSubview(status)

        button.title = "Prijava"
        button.bezelStyle = .rounded
        button.keyEquivalent = "\r"
        button.target = self
        button.action = #selector(submit)
        v.addSubview(button)

        w.contentView = v
        window = w
    }

    func show() {
        if window == nil {
            build()
        }
        status.stringValue = ""
        NSApp.activate(ignoringOtherApps: true)
        window?.center()
        window?.makeKeyAndOrderFront(nil)
        window?.makeFirstResponder(email)
    }

    @objc private func submit() {
        let e = email.stringValue.trimmingCharacters(in: .whitespacesAndNewlines)
        let p = pass.stringValue
        if e.isEmpty || p.isEmpty {
            status.stringValue = "Vpiši e-naslov in geslo."
            return
        }
        button.isEnabled = false
        status.textColor = NSColor.secondaryLabelColor
        status.stringValue = "Prijavljam ..."
        Account.shared.signIn(email: e, password: p) { ok, msg in
            self.button.isEnabled = true
            if ok {
                self.pass.stringValue = ""
                self.window?.orderOut(nil)
                self.onDone?()
            } else {
                self.status.textColor = NSColor.systemRed
                self.status.stringValue = msg
            }
        }
    }
}

// MARK: - Nastavitve (shranjene na tem racunalniku)

enum Cfg {
    private static let d = UserDefaults.standard

    /** "toggle": pritisni za zacetek in se enkrat za konec. "hold": drzi, dokler govoris. */
    static var mode: String {
        get { return d.string(forKey: "mode") ?? "toggle" }
        set { d.set(newValue, forKey: "mode") }
    }
    /** "combo": kombinacija tipk. "ropt": samo desna tipka Option. */
    static var hkType: String {
        get { return d.string(forKey: "hkType") ?? "combo" }
        set { d.set(newValue, forKey: "hkType") }
    }
    static var hkCode: Int {
        get { return d.object(forKey: "hkCode") == nil ? kVK_ANSI_D : d.integer(forKey: "hkCode") }
        set { d.set(newValue, forKey: "hkCode") }
    }
    static var hkMods: Int {
        get { return d.object(forKey: "hkMods") == nil ? (controlKey | optionKey) : d.integer(forKey: "hkMods") }
        set { d.set(newValue, forKey: "hkMods") }
    }
    static var hkName: String {
        get { return d.string(forKey: "hkName") ?? "⌃⌥D" }
        set { d.set(newValue, forKey: "hkName") }
    }
    static var style: String {
        get { return d.string(forKey: "style") ?? "none" }
        set { d.set(newValue, forKey: "style") }
    }
    static var hotLabel: String {
        return hkType == "ropt" ? "desni ⌥" : hkName
    }
}

final class SettingsWindow: NSObject {
    private var window: NSWindow?
    private let keyLabel = NSTextField(labelWithString: "")
    private let recordBtn = NSButton(frame: NSRect(x: 250, y: 286, width: 160, height: 32))
    private let roptBox = NSButton(checkboxWithTitle: "Namesto kombinacije uporabi samo desno tipko Option (⌥)", target: nil, action: nil)
    private let modeToggle = NSButton(radioButtonWithTitle: "Pritisni za začetek, pritisni še enkrat za konec", target: nil, action: nil)
    private let modeHold = NSButton(radioButtonWithTitle: "Drži, dokler govoriš, in spusti za konec", target: nil, action: nil)
    private let stylePop = NSPopUpButton(frame: NSRect(x: 28, y: 100, width: 250, height: 28), pullsDown: false)
    private let hint = NSTextField(wrappingLabelWithString: "")
    private var monitor: Any?
    private let styles = ["none", "casual", "formal"]

    /** Bliznjica ali nacin sta se spremenila. */
    var onChange: (() -> Void)?
    /** true: snemamo novo bliznjico, stara mora biti ta cas izklopljena. */
    var onRecording: ((Bool) -> Void)?

    private func caption(_ s: String, _ y: CGFloat) -> NSTextField {
        let t = NSTextField(labelWithString: s)
        t.frame = NSRect(x: 30, y: y, width: 380, height: 16)
        t.font = NSFont.systemFont(ofSize: 11.5, weight: .semibold)
        t.textColor = NSColor.secondaryLabelColor
        return t
    }

    private func build() {
        let w = NSWindow(contentRect: NSRect(x: 0, y: 0, width: 440, height: 400), styleMask: [.titled, .closable], backing: .buffered, defer: false)
        w.title = "foqs. diktat - nastavitve"
        w.isReleasedWhenClosed = false
        let v = NSView(frame: NSRect(x: 0, y: 0, width: 440, height: 400))

        let title = NSTextField(labelWithString: "Nastavitve")
        title.frame = NSRect(x: 30, y: 352, width: 380, height: 26)
        title.font = NSFont.systemFont(ofSize: 18, weight: .semibold)
        v.addSubview(title)

        v.addSubview(caption("Bližnjica za narek", 324))
        keyLabel.frame = NSRect(x: 30, y: 288, width: 210, height: 28)
        keyLabel.font = NSFont.systemFont(ofSize: 20, weight: .semibold)
        v.addSubview(keyLabel)

        recordBtn.title = "Posnemi novo"
        recordBtn.bezelStyle = .rounded
        recordBtn.target = self
        recordBtn.action = #selector(toggleRecord)
        v.addSubview(recordBtn)

        roptBox.frame = NSRect(x: 28, y: 256, width: 390, height: 20)
        roptBox.target = self
        roptBox.action = #selector(pickRopt)
        v.addSubview(roptBox)

        v.addSubview(caption("Način", 222))
        modeToggle.frame = NSRect(x: 28, y: 194, width: 390, height: 20)
        modeToggle.target = self
        modeToggle.action = #selector(pickMode(_:))
        v.addSubview(modeToggle)
        modeHold.frame = NSRect(x: 28, y: 170, width: 390, height: 20)
        modeHold.target = self
        modeHold.action = #selector(pickMode(_:))
        v.addSubview(modeHold)

        v.addSubview(caption("Slog zapisa", 136))
        stylePop.addItems(withTitles: ["Brez (surov prepis)", "Pogovorno", "Formalno"])
        stylePop.target = self
        stylePop.action = #selector(pickStyle)
        v.addSubview(stylePop)

        hint.frame = NSRect(x: 30, y: 18, width: 380, height: 66)
        hint.font = NSFont.systemFont(ofSize: 11.5)
        hint.textColor = NSColor.secondaryLabelColor
        v.addSubview(hint)

        w.contentView = v
        window = w
    }

    private func defaultHint() -> String {
        return "Kombinacija mora imeti vsaj eno od tipk ⌃ ⌥ ⌘, lahko pa je tudi sama tipka F (npr. F5). Desna tipka Option deluje šele, ko aplikaciji dovoliš Dostopnost."
    }

    private func refresh() {
        let ropt = Cfg.hkType == "ropt"
        keyLabel.stringValue = monitor != nil ? "Pritisni tipke ..." : Cfg.hkName
        keyLabel.textColor = ropt ? NSColor.tertiaryLabelColor : NSColor.labelColor
        recordBtn.title = monitor != nil ? "Prekliči" : "Posnemi novo"
        roptBox.state = ropt ? .on : .off
        modeToggle.state = Cfg.mode == "hold" ? .off : .on
        modeHold.state = Cfg.mode == "hold" ? .on : .off
        stylePop.selectItem(at: styles.firstIndex(of: Cfg.style) ?? 0)
    }

    func show() {
        if window == nil {
            build()
        }
        hint.stringValue = defaultHint()
        refresh()
        NSApp.activate(ignoringOtherApps: true)
        window?.center()
        window?.makeKeyAndOrderFront(nil)
    }

    @objc private func pickMode(_ sender: NSButton) {
        Cfg.mode = (sender === modeHold) ? "hold" : "toggle"
        refresh()
        onChange?()
    }

    @objc private func pickRopt() {
        Cfg.hkType = roptBox.state == .on ? "ropt" : "combo"
        refresh()
        onChange?()
    }

    @objc private func pickStyle() {
        let i = stylePop.indexOfSelectedItem
        if i >= 0 && i < styles.count {
            Cfg.style = styles[i]
        }
    }

    @objc private func toggleRecord() {
        if monitor != nil {
            stopRecord()
            return
        }
        onRecording?(true)
        hint.stringValue = "Pritisni kombinacijo, ki jo želiš. Esc prekliče."
        monitor = NSEvent.addLocalMonitorForEvents(matching: [.keyDown]) { [weak self] e in
            self?.captured(e)
            return nil
        }
        refresh()
    }

    private func stopRecord() {
        if let m = monitor {
            NSEvent.removeMonitor(m)
        }
        monitor = nil
        hint.stringValue = defaultHint()
        refresh()
        onRecording?(false)
    }

    private func captured(_ e: NSEvent) {
        let code = Int(e.keyCode)
        if code == kVK_Escape {
            stopRecord()
            return
        }
        let f = e.modifierFlags
        var mods = 0
        var name = ""
        if f.contains(.control) {
            mods |= controlKey
            name += "⌃"
        }
        if f.contains(.option) {
            mods |= optionKey
            name += "⌥"
        }
        if f.contains(.shift) {
            mods |= shiftKey
            name += "⇧"
        }
        if f.contains(.command) {
            mods |= cmdKey
            name += "⌘"
        }
        let fkeys: [Int: String] = [
            kVK_F1: "F1", kVK_F2: "F2", kVK_F3: "F3", kVK_F4: "F4", kVK_F5: "F5", kVK_F6: "F6",
            kVK_F7: "F7", kVK_F8: "F8", kVK_F9: "F9", kVK_F10: "F10", kVK_F11: "F11", kVK_F12: "F12",
            kVK_F13: "F13", kVK_F14: "F14", kVK_F15: "F15", kVK_F16: "F16", kVK_F17: "F17", kVK_F18: "F18", kVK_F19: "F19"
        ]
        let isF = fkeys[code] != nil
        var key = fkeys[code] ?? ""
        if key.isEmpty {
            if code == kVK_Space {
                key = "Space"
            } else if code == kVK_Return {
                key = "Return"
            } else if code == kVK_Tab {
                key = "Tab"
            } else {
                key = (e.charactersIgnoringModifiers ?? "").uppercased()
            }
        }
        if key.isEmpty {
            return
        }
        let strong = (mods & (controlKey | optionKey | cmdKey)) != 0
        if !strong && !isF {
            hint.stringValue = "Dodaj vsaj eno od tipk ⌃ ⌥ ⌘, da bližnjica ne moti pisanja. Poskusi še enkrat ali pritisni Esc."
            return
        }
        Cfg.hkCode = code
        Cfg.hkMods = mods
        Cfg.hkName = name + key
        Cfg.hkType = "combo"
        stopRecord()
        onChange?()
    }
}

// MARK: - Aplikacija

final class AppDelegate: NSObject, NSApplicationDelegate, NSMenuDelegate {
    static var shared: AppDelegate?

    private let item = NSStatusBar.system.statusItem(withLength: NSStatusItem.variableLength)
    private let menu = NSMenu()
    private let dict = Dictation()
    private let hud = Hud()
    private let login = LoginWindow()
    private let settings = SettingsWindow()
    private var hotRef: EventHotKeyRef?
    private var askedAx = false
    private var recording = false
    private var holdStart = Date()
    private var flagGlobal: Any?
    private var flagLocal: Any?
    private var roptDown = false

    func applicationDidFinishLaunching(_ notification: Notification) {
        AppDelegate.shared = self
        buildMainMenu()
        setIcon(false)
        menu.delegate = self
        item.menu = menu
        installHotKeyHandler()
        applyHotKey()

        dict.onChange = { [weak self] in
            self?.render()
        }
        dict.onResult = { [weak self] text in
            self?.got(text)
        }
        dict.onFail = { [weak self] msg in
            self?.setIcon(false)
            self?.hud.show("Ni šlo", msg, color: NSColor.systemRed, autoHide: 4)
        }
        login.onDone = { [weak self] in
            self?.hud.show("Prijavljen", "Bližnjica za narek: " + Cfg.hotLabel, color: K.teal, autoHide: 4)
        }
        settings.onChange = { [weak self] in
            self?.applyHotKey()
        }
        settings.onRecording = { [weak self] rec in
            guard let s = self else {
                return
            }
            s.recording = rec
            if rec {
                s.unregisterHotKey()
            } else {
                s.applyHotKey()
            }
        }

        if Account.shared.loggedIn {
            hud.show("foqs. diktat teče", "Bližnjica za narek: " + Cfg.hotLabel, color: K.teal, autoHide: 3.5)
        } else {
            login.show()
        }
    }

    // ----- ikona in trak

    private func setIcon(_ active: Bool) {
        guard let b = item.button else {
            return
        }
        let name = active ? "waveform" : "mic"
        if let img = NSImage(systemSymbolName: name, accessibilityDescription: "foqs. diktat") {
            img.isTemplate = true
            b.image = img
            b.title = ""
        } else {
            b.image = nil
            b.title = active ? "● diktat" : "diktat"
        }
    }

    private func tail(_ s: String) -> String {
        let t = s.trimmingCharacters(in: .whitespacesAndNewlines)
        return t.count > 90 ? String(t.suffix(90)) : t
    }

    private func render() {
        switch dict.state {
        case .listening:
            setIcon(true)
            let how = Cfg.mode == "hold" ? "spusti za konec" : (Cfg.hotLabel + " za konec")
            hud.show("Poslušam ... " + how, tail(dict.liveText), color: NSColor.systemRed, autoHide: 0)
        case .finishing:
            setIcon(true)
            hud.show("Zaključujem ...", tail(dict.liveText), color: K.teal, autoHide: 0)
        case .idle:
            setIcon(false)
        }
    }

    private func got(_ text: String) {
        if text.isEmpty {
            hud.show("Nič nisem slišal", "Poskusi še enkrat.", color: NSColor.systemOrange, autoHide: 2.5)
            return
        }
        let st = Cfg.style
        if st == "none" {
            paste(text)
            return
        }
        hud.show("Urejam ...", tail(text), color: K.teal, autoHide: 0)
        Account.shared.restyle(text, style: st) { out in
            self.paste(out ?? text)
        }
    }

    /** Besedilo gre v odlozisce in se s Cmd+V vpise tja, kjer je kurzor. Staro odlozisce se vrne. */
    private func paste(_ text: String) {
        let pb = NSPasteboard.general
        let old = pb.string(forType: .string)
        pb.clearContents()
        pb.setString(text, forType: .string)

        if !AXIsProcessTrusted() {
            if !askedAx {
                askedAx = true
                askAccessibility()
            }
            hud.show("Besedilo je v odložišču", "Pritisni ⌘V. Za samodejni vpis dovoli Dostopnost.", color: K.teal, autoHide: 6)
            return
        }
        let shown = tail(text)
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.08) {
            let src = CGEventSource(stateID: .combinedSessionState)
            let down = CGEvent(keyboardEventSource: src, virtualKey: CGKeyCode(kVK_ANSI_V), keyDown: true)
            let up = CGEvent(keyboardEventSource: src, virtualKey: CGKeyCode(kVK_ANSI_V), keyDown: false)
            down?.flags = .maskCommand
            up?.flags = .maskCommand
            down?.post(tap: .cghidEventTap)
            up?.post(tap: .cghidEventTap)
            self.hud.show("Vpisano", shown, color: K.teal, autoHide: 1.8)
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.9) {
                if let o = old, pb.string(forType: .string) == text {
                    pb.clearContents()
                    pb.setString(o, forType: .string)
                }
            }
        }
    }

    private func askAccessibility() {
        let key = kAXTrustedCheckOptionPrompt.takeUnretainedValue() as String
        let opts = [key: true] as CFDictionary
        _ = AXIsProcessTrustedWithOptions(opts)
    }

    // ----- bliznjica

    /** Tipka bliznjice je sla dol (down = true) ali gor. */
    func hotEvent(_ down: Bool) {
        if recording {
            return
        }
        if Cfg.mode == "hold" {
            if down {
                if dict.state == .idle {
                    holdStart = Date()
                    dict.start()
                }
            } else if dict.state == .listening {
                if Date().timeIntervalSince(holdStart) < 0.35 {
                    // prekratek pritisk: verjetno po nesreci
                    dict.cancel()
                    hud.show("Drži tipko, dokler govoriš", "Spusti jo, ko končaš.", color: NSColor.systemOrange, autoHide: 2.2)
                } else {
                    dict.stop()
                }
            }
        } else if down {
            dict.toggle()
        }
    }

    private func installHotKeyHandler() {
        var specs = [
            EventTypeSpec(eventClass: OSType(kEventClassKeyboard), eventKind: UInt32(kEventHotKeyPressed)),
            EventTypeSpec(eventClass: OSType(kEventClassKeyboard), eventKind: UInt32(kEventHotKeyReleased))
        ]
        InstallEventHandler(GetApplicationEventTarget(), { _, ev, _ -> OSStatus in
            let down = GetEventKind(ev) == UInt32(kEventHotKeyPressed)
            DispatchQueue.main.async {
                AppDelegate.shared?.hotEvent(down)
            }
            return noErr
        }, 2, &specs, nil, nil)
    }

    private func unregisterHotKey() {
        if let r = hotRef {
            UnregisterEventHotKey(r)
            hotRef = nil
        }
        if let m = flagGlobal {
            NSEvent.removeMonitor(m)
            flagGlobal = nil
        }
        if let m = flagLocal {
            NSEvent.removeMonitor(m)
            flagLocal = nil
        }
        roptDown = false
    }

    /** Vklopi bliznjico po trenutnih nastavitvah. */
    private func applyHotKey() {
        unregisterHotKey()
        if Cfg.hkType == "ropt" {
            if !AXIsProcessTrusted() {
                askAccessibility()
            }
            flagGlobal = NSEvent.addGlobalMonitorForEvents(matching: .flagsChanged) { [weak self] e in
                self?.flags(e)
            }
            flagLocal = NSEvent.addLocalMonitorForEvents(matching: .flagsChanged) { [weak self] e in
                self?.flags(e)
                return e
            }
            return
        }
        let id = EventHotKeyID(signature: OSType(0x46514454), id: 1)
        var ref: EventHotKeyRef?
        let st = RegisterEventHotKey(UInt32(Cfg.hkCode), UInt32(Cfg.hkMods), id, GetApplicationEventTarget(), 0, &ref)
        if st == noErr {
            hotRef = ref
        } else {
            hud.show("Bližnjica " + Cfg.hkName + " je zasedena", "Izberi drugo: ikona v menijski vrstici - Nastavitve.", color: NSColor.systemOrange, autoHide: 5)
        }
    }

    /** Desna tipka Option: sistem javi samo spremembo, zato stanje vodimo sami. */
    private func flags(_ e: NSEvent) {
        if Int(e.keyCode) != kVK_RightOption {
            return
        }
        let down = e.modifierFlags.contains(.option) && !roptDown
        if down == roptDown {
            return
        }
        roptDown = down
        hotEvent(down)
    }

    // ----- meni

    private func add(_ m: NSMenu, _ title: String, _ sel: Selector?, _ obj: Any? = nil, on: Bool = false) {
        let i = NSMenuItem(title: title, action: sel, keyEquivalent: "")
        i.target = self
        i.representedObject = obj
        i.state = on ? .on : .off
        if sel == nil {
            i.isEnabled = false
        }
        m.addItem(i)
    }

    func menuNeedsUpdate(_ m: NSMenu) {
        m.removeAllItems()
        m.autoenablesItems = false
        let busy = dict.state != .idle
        add(m, (busy ? "Končaj narek" : "Začni narek") + "    " + Cfg.hotLabel, #selector(menuToggle))
        m.addItem(NSMenuItem.separator())

        let sm = NSMenu()
        sm.autoenablesItems = false
        add(sm, "Brez (surov prepis)", #selector(pickStyle(_:)), "none", on: Cfg.style == "none")
        add(sm, "Pogovorno", #selector(pickStyle(_:)), "casual", on: Cfg.style == "casual")
        add(sm, "Formalno", #selector(pickStyle(_:)), "formal", on: Cfg.style == "formal")
        let si = NSMenuItem(title: "Slog zapisa", action: nil, keyEquivalent: "")
        si.submenu = sm
        m.addItem(si)

        add(m, "Nastavitve ...", #selector(menuSettings))
        if !AXIsProcessTrusted() {
            add(m, "Dovoli samodejni vpis (Dostopnost) ...", #selector(menuAx))
        }
        m.addItem(NSMenuItem.separator())
        if Account.shared.loggedIn {
            add(m, Account.shared.email, nil)
            add(m, "Odjava", #selector(menuSignOut))
        } else {
            add(m, "Prijava ...", #selector(menuLogin))
        }
        m.addItem(NSMenuItem.separator())
        add(m, "Izhod", #selector(menuQuit))
    }

    @objc private func menuToggle() {
        // meni se mora najprej zapreti, da fokus ostane v aplikaciji, kamor pises
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.15) {
            self.dict.toggle()
        }
    }

    @objc private func pickStyle(_ sender: NSMenuItem) {
        if let s = sender.representedObject as? String {
            Cfg.style = s
        }
    }

    @objc private func menuSettings() {
        settings.show()
    }

    @objc private func menuAx() {
        askAccessibility()
    }

    @objc private func menuLogin() {
        login.show()
    }

    @objc private func menuSignOut() {
        Account.shared.signOut()
        login.show()
    }

    @objc private func menuQuit() {
        NSApp.terminate(nil)
    }

    /** Glavni meni je potreben samo zato, da v oknih delajo Cmd+V, Cmd+C in Cmd+A. */
    private func buildMainMenu() {
        let main = NSMenu()
        let appItem = NSMenuItem()
        main.addItem(appItem)
        let appMenu = NSMenu()
        appMenu.addItem(NSMenuItem(title: "Izhod", action: #selector(NSApplication.terminate(_:)), keyEquivalent: "q"))
        appItem.submenu = appMenu

        let editItem = NSMenuItem()
        main.addItem(editItem)
        let edit = NSMenu(title: "Urejanje")
        edit.addItem(NSMenuItem(title: "Izreži", action: #selector(NSText.cut(_:)), keyEquivalent: "x"))
        edit.addItem(NSMenuItem(title: "Kopiraj", action: #selector(NSText.copy(_:)), keyEquivalent: "c"))
        edit.addItem(NSMenuItem(title: "Prilepi", action: #selector(NSText.paste(_:)), keyEquivalent: "v"))
        edit.addItem(NSMenuItem(title: "Izberi vse", action: #selector(NSText.selectAll(_:)), keyEquivalent: "a"))
        editItem.submenu = edit
        NSApp.mainMenu = main
    }
}

// MARK: - Zagon

let app = NSApplication.shared
let delegate = AppDelegate()
app.delegate = delegate
app.setActivationPolicy(.accessory)
app.run()
