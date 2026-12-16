// foqs. diktat za Mac
// Ikona v menijski vrstici in bliznjica. Pritisnes, govoris, pritisnes: besedilo se vpise tja, kjer je kurzor.
// Ista prijava in isti streznik kot Android aplikacija. Zvoka in besedila ne shranjujemo nikamor.

import Cocoa
import AVFoundation
import Carbon.HIToolbox
import ApplicationServices
import QuartzCore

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

    func call(_ body: [String: Any], fn: String = "diktat", done: @escaping (Int, [String: Any]) -> Void) {
        token { t in
            guard let t = t else {
                done(0, [:])
                return
            }
            self.post(K.base + "/functions/v1/" + fn, bearer: t, body: body, done: done)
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
    /** Koliko znakov v liveText je ze dokoncnih. Ostalo se lahko se spremeni. */
    var finalCount: Int {
        return finalText.count
    }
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

// MARK: - Trak na dnu zaslona (steklo v slogu macOS)

final class Hud {
    private let panel: NSPanel
    private let glass = NSVisualEffectView(frame: NSRect(x: 0, y: 0, width: 520, height: 88))
    private let edge = NSView(frame: NSRect(x: 0, y: 0, width: 520, height: 88))
    private let dotHost = NSView(frame: NSRect(x: 12, y: 47, width: 32, height: 32))
    private let core = CALayer()
    private let halo = CALayer()
    private let label = NSTextField(labelWithString: "")
    private let sub = NSTextField(wrappingLabelWithString: "")
    private var hideWork: DispatchWorkItem?
    private var pulsing = false
    private var spinning = false
    private let spinner = Spin.make(size: 20, color: K.teal, line: 1.8, step: 3.2)
    private var token = 0
    private let w: CGFloat = 520
    private let h: CGFloat = 88

    /** Zaslon, na katerem je okno, v katerega uporabnik pise. Nastavi se ob zacetku nareka. */
    var pinned: NSScreen?

    init() {
        panel = NSPanel(contentRect: NSRect(x: 0, y: 0, width: 520, height: 88), styleMask: [.borderless, .nonactivatingPanel], backing: .buffered, defer: false)
        panel.isOpaque = false
        panel.backgroundColor = NSColor.clear
        panel.level = .statusBar
        panel.hasShadow = true
        panel.ignoresMouseEvents = true
        panel.hidesOnDeactivate = false
        panel.collectionBehavior = [.canJoinAllSpaces, .fullScreenAuxiliary, .stationary]
        panel.appearance = NSAppearance(named: .vibrantDark)

        // Sistemsko steklo: zamegli tisto, kar je za trakom. Oblika pride iz maske, ne iz zaobljene plasti,
        // sicer v vogalih ostane svetel kvadrat. Steklo je rahlo prosojno, besedilo nad njim pa ne.
        glass.material = .hudWindow
        glass.blendingMode = .behindWindow
        glass.state = .active
        glass.maskImage = Hud.roundedMask(22)
        glass.alphaValue = 0.74

        // tanka svetla obroba cez steklo
        edge.wantsLayer = true
        edge.layer?.cornerRadius = 22
        edge.layer?.borderWidth = 1
        edge.layer?.borderColor = NSColor(white: 1, alpha: 0.22).cgColor
        edge.layer?.backgroundColor = NSColor(white: 1, alpha: 0.03).cgColor

        dotHost.wantsLayer = true
        dotHost.layer?.masksToBounds = false
        halo.frame = CGRect(x: 10, y: 10, width: 12, height: 12)
        halo.cornerRadius = 6
        halo.opacity = 0
        core.frame = CGRect(x: 10, y: 10, width: 12, height: 12)
        core.cornerRadius = 6
        dotHost.layer?.addSublayer(halo)
        dotHost.layer?.addSublayer(core)
        spinner.frame = CGRect(x: 6, y: 6, width: 20, height: 20)
        spinner.isHidden = true
        dotHost.layer?.addSublayer(spinner)

        label.frame = NSRect(x: 48, y: 53, width: w - 68, height: 20)
        label.font = NSFont.systemFont(ofSize: 13.5, weight: .semibold)
        label.textColor = NSColor.white
        label.lineBreakMode = .byTruncatingTail

        sub.frame = NSRect(x: 22, y: 10, width: w - 44, height: 38)
        sub.maximumNumberOfLines = 2
        sub.wantsLayer = true
        sub.cell?.wraps = true
        sub.cell?.truncatesLastVisibleLine = true

        let root = NSView(frame: NSRect(x: 0, y: 0, width: w, height: h))
        root.addSubview(glass)
        root.addSubview(edge)
        root.addSubview(dotHost)
        root.addSubview(label)
        root.addSubview(sub)
        panel.contentView = root
    }

    /** Raztegljiva maska z zaobljenimi vogali za steklo. */
    static func roundedMask(_ radius: CGFloat) -> NSImage {
        let d = radius * 2 + 1
        let img = NSImage(size: NSSize(width: d, height: d), flipped: false) { rect in
            NSColor.black.setFill()
            NSBezierPath(roundedRect: rect, xRadius: radius, yRadius: radius).fill()
            return true
        }
        img.capInsets = NSEdgeInsets(top: radius, left: radius, bottom: radius, right: radius)
        img.resizingMode = .stretch
        return img
    }

    /** Zaslon z oknom, ki ima fokus. Ce se ga ne da ugotoviti, zaslon, kjer je miska. */
    static func targetScreen() -> NSScreen? {
        if AXIsProcessTrusted(), let app = NSWorkspace.shared.frontmostApplication {
            let ax = AXUIElementCreateApplication(app.processIdentifier)
            var winRef: CFTypeRef?
            if AXUIElementCopyAttributeValue(ax, kAXFocusedWindowAttribute as CFString, &winRef) == .success, let wr = winRef {
                let win = wr as! AXUIElement
                var posRef: CFTypeRef?
                var sizeRef: CFTypeRef?
                let okP = AXUIElementCopyAttributeValue(win, kAXPositionAttribute as CFString, &posRef) == .success
                let okS = AXUIElementCopyAttributeValue(win, kAXSizeAttribute as CFString, &sizeRef) == .success
                if okP && okS, let pr = posRef, let sr = sizeRef {
                    var p = CGPoint.zero
                    var s = CGSize.zero
                    _ = AXValueGetValue(pr as! AXValue, .cgPoint, &p)
                    _ = AXValueGetValue(sr as! AXValue, .cgSize, &s)
                    // Dostopnost steje od zgornjega roba glavnega zaslona navzdol, okna pa od spodaj navzgor.
                    if let primary = NSScreen.screens.first, s.width > 0 {
                        let c = NSPoint(x: p.x + s.width / 2, y: primary.frame.height - (p.y + s.height / 2))
                        for sc in NSScreen.screens where sc.frame.contains(c) {
                            return sc
                        }
                    }
                }
            }
        }
        let m = NSEvent.mouseLocation
        for sc in NSScreen.screens where sc.frame.contains(m) {
            return sc
        }
        return NSScreen.main ?? NSScreen.screens.first
    }

    /** Pika: med snemanjem utripa in oddaja krog. */
    private func setDot(_ color: NSColor, pulse: Bool, spin: Bool = false) {
        core.backgroundColor = color.cgColor
        halo.backgroundColor = color.cgColor
        // med urejanjem piko zamenjajo vrteci obroci
        if spin != spinning {
            spinning = spin
            core.isHidden = spin
            spinner.isHidden = !spin
            Spin.run(spinner, on: spin)
        }
        if pulse == pulsing {
            return
        }
        pulsing = pulse
        halo.removeAllAnimations()
        core.removeAllAnimations()
        if !pulse {
            return
        }
        let grow = CABasicAnimation(keyPath: "transform.scale")
        grow.fromValue = 1.0
        grow.toValue = 2.6
        let fade = CABasicAnimation(keyPath: "opacity")
        fade.fromValue = 0.55
        fade.toValue = 0.0
        let group = CAAnimationGroup()
        group.animations = [grow, fade]
        group.duration = 1.3
        group.repeatCount = Float.infinity
        group.timingFunction = CAMediaTimingFunction(name: .easeOut)
        halo.add(group, forKey: "pulse")

        let breath = CABasicAnimation(keyPath: "opacity")
        breath.fromValue = 1.0
        breath.toValue = 0.6
        breath.duration = 0.65
        breath.autoreverses = true
        breath.repeatCount = Float.infinity
        core.add(breath, forKey: "breath")
    }

    /**
     * Besedilo v dveh vrsticah: zadnjih priblizno 120 znakov, od zacetka besede.
     * finalCount: koliko znakov je ze dokoncnih (belih). Ostali so se v nastajanju (bledi). -1: navaden napis.
     */
    private func setText(_ text: String, finalCount: Int) {
        let chars = Array(text)
        var drop = 0
        while drop < chars.count && (chars[drop] == " " || chars[drop] == "\n") {
            drop += 1
        }
        var cut = max(drop, chars.count - 120)
        if cut > drop {
            while cut < chars.count && chars[cut] != " " {
                cut += 1
            }
            if cut < chars.count {
                cut += 1
            }
        }
        let prefix = cut > drop ? "… " : ""
        let shown = prefix + String(chars[cut...])
        let s = NSMutableAttributedString(string: shown)
        let all = NSRange(location: 0, length: s.length)
        s.addAttribute(.font, value: NSFont.systemFont(ofSize: 13.5), range: all)
        if finalCount < 0 {
            s.addAttribute(.foregroundColor, value: NSColor(white: 1, alpha: 0.72), range: all)
        } else {
            s.addAttribute(.foregroundColor, value: NSColor(white: 1, alpha: 0.45), range: all)
            let fc = min(max(finalCount, cut), chars.count)
            let finalPart = prefix + String(chars[cut..<fc])
            let flen = min((finalPart as NSString).length, s.length)
            if flen > 0 {
                s.addAttribute(.foregroundColor, value: NSColor.white, range: NSRange(location: 0, length: flen))
            }
        }
        if sub.attributedStringValue.string != shown {
            // mehak prehod, da besede ne skacejo
            let t = CATransition()
            t.type = .fade
            t.duration = 0.16
            sub.layer?.add(t, forKey: "fade")
        }
        sub.attributedStringValue = s
    }

    func show(_ title: String, _ text: String, color: NSColor, autoHide: Double, finalCount: Int = -1, pulse: Bool = false, spin: Bool = false) {
        hideWork?.cancel()
        hideWork = nil
        token += 1
        label.stringValue = title
        setText(text, finalCount: finalCount)
        setDot(color, pulse: pulse, spin: spin)
        if let s = pinned ?? Hud.targetScreen() {
            let f = s.visibleFrame
            panel.setFrameOrigin(NSPoint(x: f.midX - w / 2, y: f.minY + 64))
        }
        // Trak pokazemo takoj in v polni vidnosti. Brez animacije prihoda, da nikoli ne obtici neviden.
        panel.alphaValue = 1
        if !panel.isVisible {
            panel.orderFrontRegardless()
            panel.invalidateShadow()
        }
        if autoHide > 0 {
            let work = DispatchWorkItem { [weak self] in
                self?.hide()
            }
            hideWork = work
            DispatchQueue.main.asyncAfter(deadline: .now() + autoHide, execute: work)
        }
    }

    func hide() {
        hideWork?.cancel()
        hideWork = nil
        if !panel.isVisible {
            return
        }
        setDot(K.teal, pulse: false)
        let t = token
        NSAnimationContext.runAnimationGroup({ ctx in
            ctx.duration = 0.22
            self.panel.animator().alphaValue = 0
        }, completionHandler: {
            // ce se je vmes trak pokazal znova, ga ne skrijemo
            if t == self.token {
                self.panel.orderOut(nil)
            }
        })
        // varovalka, ce se animacija ne izvede
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.4) {
            if t == self.token && self.panel.isVisible {
                self.panel.orderOut(nil)
            }
        }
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
    /** "combo": kombinacija tipk. "ropt": samo desna tipka Option. "ropt2": dvakrat desna tipka Option. */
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
    /** Belezenje odlozisca. Privzeto vklopljeno. */
    static var clipOn: Bool {
        get { return d.object(forKey: "clipOn") == nil ? true : d.bool(forKey: "clipOn") }
        set { d.set(newValue, forKey: "clipOn") }
    }
    /** Dvakrat leva tipka Option odpre hitri izbor iz odlozisca. Privzeto vklopljeno. */
    static var clipLeft: Bool {
        get { return d.object(forKey: "clipLeft") == nil ? true : d.bool(forKey: "clipLeft") }
        set { d.set(newValue, forKey: "clipLeft") }
    }
    /** Ikona v Docku. Privzeto vklopljena. */
    static var dock: Bool {
        get { return d.object(forKey: "dock") == nil ? true : d.bool(forKey: "dock") }
        set { d.set(newValue, forKey: "dock") }
    }
    static var hotLabel: String {
        if hkType == "ropt2" {
            return "2x desni ⌥"
        }
        return hkType == "ropt" ? "desni ⌥" : hkName
    }
    /** Kako se narek konca, za napis na traku. */
    static var stopLabel: String {
        if hkType == "ropt2" {
            return "desni ⌥ za konec"
        }
        return mode == "hold" ? "spusti za konec" : (hotLabel + " za konec")
    }
    /** Opis nacina za glavno okno. */
    static var howLabel: String {
        if hkType == "ropt2" {
            return "dvakrat za začetek, enkrat za konec"
        }
        return mode == "hold" ? "drži, dokler govoriš" : "pritisni za začetek in konec"
    }
}

final class SettingsWindow: NSObject {
    private var window: NSWindow?
    private let keyLabel = NSTextField(labelWithString: "")
    private let recordBtn = NSButton(frame: NSRect(x: 250, y: 286, width: 160, height: 32))
    private let roptBox = NSButton(checkboxWithTitle: "Namesto kombinacije uporabi samo desno tipko Option (⌥)", target: nil, action: nil)
    private let ropt2Box = NSButton(checkboxWithTitle: "Dvakrat hitro pritisni desno tipko Option (⌥) za začetek", target: nil, action: nil)
    private let dockBox = NSButton(checkboxWithTitle: "Ikona v Docku", target: nil, action: nil)
    private let clipBox = NSButton(checkboxWithTitle: "Beleži odložišče (24 ur, samo na tem Macu)", target: nil, action: nil)
    private let clipLeftBox = NSButton(checkboxWithTitle: "Dvakrat levi Option (⌥) odpre odložišče. Vedno deluje tudi ⌃⌥V.", target: nil, action: nil)
    private let modeToggle = NSButton(radioButtonWithTitle: "Pritisni za začetek, pritisni še enkrat za konec", target: nil, action: nil)
    private let modeHold = NSButton(radioButtonWithTitle: "Drži, dokler govoriš, in spusti za konec", target: nil, action: nil)
    private let stylePop = NSPopUpButton(frame: NSRect(x: 28, y: 76, width: 250, height: 28), pullsDown: false)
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
        let w = NSWindow(contentRect: NSRect(x: 0, y: 0, width: 440, height: 470), styleMask: [.titled, .closable], backing: .buffered, defer: false)
        w.title = "foqs. diktat - nastavitve"
        w.isReleasedWhenClosed = false
        let v = NSView(frame: NSRect(x: 0, y: 70, width: 440, height: 400))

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

        ropt2Box.frame = NSRect(x: 28, y: 232, width: 390, height: 20)
        ropt2Box.target = self
        ropt2Box.action = #selector(pickRopt2)
        v.addSubview(ropt2Box)

        v.addSubview(caption("Način", 198))
        modeToggle.frame = NSRect(x: 28, y: 170, width: 390, height: 20)
        modeToggle.target = self
        modeToggle.action = #selector(pickMode(_:))
        v.addSubview(modeToggle)
        modeHold.frame = NSRect(x: 28, y: 146, width: 390, height: 20)
        modeHold.target = self
        modeHold.action = #selector(pickMode(_:))
        v.addSubview(modeHold)

        v.addSubview(caption("Slog zapisa", 112))
        stylePop.addItems(withTitles: ["Brez (surov prepis)", "Pogovorno", "Formalno"])
        stylePop.target = self
        stylePop.action = #selector(pickStyle)
        v.addSubview(stylePop)

        dockBox.frame = NSRect(x: 296, y: 80, width: 130, height: 20)
        dockBox.target = self
        dockBox.action = #selector(pickDock)
        v.addSubview(dockBox)

        hint.frame = NSRect(x: 30, y: 8, width: 380, height: 58)
        hint.font = NSFont.systemFont(ofSize: 11.5)
        hint.textColor = NSColor.secondaryLabelColor
        v.addSubview(hint)

        // spodnji del: odlozisce
        let outer = NSView(frame: NSRect(x: 0, y: 0, width: 440, height: 470))
        outer.addSubview(v)
        let sep = NSView(frame: NSRect(x: 30, y: 70, width: 380, height: 1))
        sep.wantsLayer = true
        sep.layer?.backgroundColor = NSColor.separatorColor.cgColor
        outer.addSubview(sep)
        clipBox.frame = NSRect(x: 28, y: 42, width: 390, height: 20)
        clipBox.target = self
        clipBox.action = #selector(pickClip)
        outer.addSubview(clipBox)
        clipLeftBox.frame = NSRect(x: 28, y: 16, width: 390, height: 20)
        clipLeftBox.target = self
        clipLeftBox.action = #selector(pickClip)
        outer.addSubview(clipLeftBox)
        w.contentView = outer
        window = w
    }

    private func defaultHint() -> String {
        return "Kombinacija mora imeti vsaj eno od tipk ⌃ ⌥ ⌘ ali biti tipka F (npr. F5). Desna tipka Option deluje šele, ko je Dostopnost dovoljena. Če se trak ne pokaže nad celozaslonsko aplikacijo, izklopi ikono v Docku."
    }

    private func refresh() {
        let ropt = Cfg.hkType != "combo"
        keyLabel.stringValue = monitor != nil ? "Pritisni tipke ..." : Cfg.hkName
        keyLabel.textColor = ropt ? NSColor.tertiaryLabelColor : NSColor.labelColor
        recordBtn.title = monitor != nil ? "Prekliči" : "Posnemi novo"
        roptBox.state = Cfg.hkType == "ropt" ? .on : .off
        ropt2Box.state = Cfg.hkType == "ropt2" ? .on : .off
        dockBox.state = Cfg.dock ? .on : .off
        clipBox.state = Cfg.clipOn ? .on : .off
        clipLeftBox.state = Cfg.clipLeft ? .on : .off
        // pri dvojnem pritisku nacin ne velja: dvakrat za zacetek, enkrat za konec
        modeToggle.isEnabled = Cfg.hkType != "ropt2"
        modeHold.isEnabled = Cfg.hkType != "ropt2"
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

    @objc private func pickClip() {
        Cfg.clipOn = clipBox.state == .on
        Cfg.clipLeft = clipLeftBox.state == .on
        onChange?()
    }

    @objc private func pickDock() {
        Cfg.dock = dockBox.state == .on
        NSApp.setActivationPolicy(Cfg.dock ? .regular : .accessory)
        // okno z nastavitvami naj ostane spredaj tudi po preklopu
        NSApp.activate(ignoringOtherApps: true)
        window?.makeKeyAndOrderFront(nil)
    }

    @objc private func pickRopt2() {
        Cfg.hkType = ropt2Box.state == .on ? "ropt2" : "combo"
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

// MARK: - Zgodovina narekov (24 ur, samo na tem Macu)

final class History {
    static let shared = History()

    struct Item {
        let t: Double
        let text: String
    }

    private let d = UserDefaults.standard
    private let keep: Double = 24 * 3600
    private(set) var items: [Item] = []
    var onChange: (() -> Void)?

    init() {
        if let arr = d.array(forKey: "history") as? [[String: Any]] {
            for o in arr {
                if let t = o["t"] as? Double, let s = o["s"] as? String {
                    items.append(Item(t: t, text: s))
                }
            }
        }
        if purge() {
            save()
        }
    }

    private func save() {
        var arr: [[String: Any]] = []
        for it in items {
            arr.append(["t": it.t, "s": it.text])
        }
        d.set(arr, forKey: "history")
    }

    /** Odstrani vse, kar je starejse od 24 ur. Vrne true, ce je kaj odstranil. */
    func purge() -> Bool {
        let cut = Date().timeIntervalSince1970 - keep
        let n = items.count
        items = items.filter { $0.t >= cut }
        if items.count != n {
            save()
            return true
        }
        return false
    }

    func add(_ text: String) {
        _ = purge()
        items.append(Item(t: Date().timeIntervalSince1970, text: text))
        if items.count > 400 {
            items.removeFirst(items.count - 400)
        }
        save()
        onChange?()
    }

    func clear() {
        items = []
        save()
        onChange?()
    }
}

// MARK: - Vrteci obroci (med urejanjem)

enum Spin {
    private static let durations: [Double] = [1.7, 2.4, 1.2]
    private static let directions: [Double] = [1, -1, 1]

    /** Trije tanki obroci iz lokov. Vrtenje vklopi run(). */
    static func make(size: CGFloat, color: NSColor, line: CGFloat, step: CGFloat) -> CALayer {
        let host = CALayer()
        host.frame = CGRect(x: 0, y: 0, width: size, height: size)
        let arcs: [Double] = [3, 2, 3]
        let alphas: [CGFloat] = [1.0, 0.6, 0.35]
        for i in 0..<3 {
            let inset: CGFloat = line / 2 + CGFloat(i) * step
            let rect = host.bounds.insetBy(dx: inset, dy: inset)
            if rect.width <= 2 {
                continue
            }
            let ring = CAShapeLayer()
            ring.frame = host.bounds
            ring.path = CGPath(ellipseIn: rect, transform: nil)
            ring.fillColor = nil
            ring.strokeColor = color.withAlphaComponent(alphas[i]).cgColor
            ring.lineWidth = line
            ring.lineCap = .round
            let c: Double = Double.pi * Double(rect.width)
            let seg: Double = c / arcs[i]
            ring.lineDashPattern = [NSNumber(value: seg * 0.58), NSNumber(value: seg * 0.42)]
            host.addSublayer(ring)
        }
        return host
    }

    static func run(_ host: CALayer, on: Bool) {
        guard let rings = host.sublayers else {
            return
        }
        for (i, ring) in rings.enumerated() {
            ring.removeAnimation(forKey: "spin")
            if !on {
                continue
            }
            let k = i % 3
            let a = CABasicAnimation(keyPath: "transform.rotation.z")
            a.fromValue = 0.0
            let turn: Double = directions[k] * 2.0 * Double.pi
            a.toValue = turn
            a.duration = durations[k]
            a.repeatCount = Float.infinity
            a.isRemovedOnCompletion = false
            ring.add(a, forKey: "spin")
        }
    }
}

// MARK: - Stolpci porabe po dnevih

final class BarChart: NSView {
    var values: [Double] = [] {
        didSet { needsDisplay = true }
    }
    var leftLabel = ""
    var rightLabel = "danes"
    var topLabel = ""

    override func draw(_ dirtyRect: NSRect) {
        let n = values.count
        if n == 0 {
            return
        }
        let labelH: CGFloat = 18
        let topH: CGFloat = 18
        let w = bounds.width
        let h = bounds.height - labelH - topH
        let mx = values.max() ?? 0
        var gap: CGFloat = 6
        if n > 45 {
            gap = 1.5
        } else if n > 14 {
            gap = 3
        }
        let gaps: CGFloat = gap * CGFloat(n - 1)
        let bw: CGFloat = (w - gaps) / CGFloat(n)
        for i in 0..<n {
            var frac: CGFloat = 0
            if mx > 0 {
                frac = CGFloat(values[i] / mx)
            }
            let bh: CGFloat = max(2, h * frac)
            let x: CGFloat = CGFloat(i) * (bw + gap)
            var color = NSColor(white: 1, alpha: 0.10)
            if i == n - 1 {
                color = K.teal
            } else if values[i] > 0 {
                color = K.teal.withAlphaComponent(0.55)
            }
            color.setFill()
            let r: CGFloat = min(3, bw / 2)
            NSBezierPath(roundedRect: NSRect(x: x, y: labelH, width: bw, height: bh), xRadius: r, yRadius: r).fill()
        }
        let attrs: [NSAttributedString.Key: Any] = [
            .font: NSFont.systemFont(ofSize: 11),
            .foregroundColor: NSColor(white: 1, alpha: 0.5)
        ]
        (leftLabel as NSString).draw(at: NSPoint(x: 0, y: 1), withAttributes: attrs)
        let rs = (rightLabel as NSString).size(withAttributes: attrs)
        (rightLabel as NSString).draw(at: NSPoint(x: w - rs.width, y: 1), withAttributes: attrs)
        (topLabel as NSString).draw(at: NSPoint(x: 0, y: bounds.height - 15), withAttributes: attrs)
    }
}

// MARK: - Zgodovina odlozisca (besedilo, slike, datoteke; 24 ur; samo na tem Macu)

final class Clip {
    static let shared = Clip()
    /** Oznaka na odloziscu za vse, kar tja zapise ta aplikacija, da tega ne belezi se enkrat. */
    static let ownType = NSPasteboard.PasteboardType("si.foqs.diktat.own")

    struct Item {
        let id: String
        var t: Double
        /** text, narek, image ali files */
        let kind: String
        let text: String
        let paths: [String]
        let file: String
        let src: String
    }

    /** Najnovejsi je prvi. */
    private(set) var items: [Item] = []
    var onChange: (() -> Void)?

    private let keep: Double = 24 * 3600
    private let maxItems = 200
    private var lastCount = NSPasteboard.general.changeCount
    private var timer: Timer?
    private var ticks = 0
    private var seq = 0
    private let dir: URL
    private let indexFile: URL

    init() {
        let fm = FileManager.default
        let base = fm.urls(for: .applicationSupportDirectory, in: .userDomainMask).first ?? fm.temporaryDirectory
        let root = base.appendingPathComponent("foqs-diktat")
        dir = root.appendingPathComponent("clips")
        indexFile = root.appendingPathComponent("odlozisce.json")
        try? fm.createDirectory(at: dir, withIntermediateDirectories: true)
        load()
        purge()
    }

    private func newId() -> String {
        seq += 1
        let ms = Int(Date().timeIntervalSince1970 * 1000)
        return "c\(ms)-\(seq)"
    }

    private func load() {
        guard let data = try? Data(contentsOf: indexFile), let any = try? JSONSerialization.jsonObject(with: data), let arr = any as? [[String: Any]] else {
            return
        }
        var out: [Item] = []
        for o in arr {
            let id = (o["id"] as? String) ?? ""
            let kind = (o["kind"] as? String) ?? ""
            if id.isEmpty || kind.isEmpty {
                continue
            }
            let t = (o["t"] as? Double) ?? 0
            let text = (o["text"] as? String) ?? ""
            let paths = (o["paths"] as? [String]) ?? []
            let file = (o["file"] as? String) ?? ""
            let src = (o["src"] as? String) ?? ""
            out.append(Item(id: id, t: t, kind: kind, text: text, paths: paths, file: file, src: src))
        }
        items = out
    }

    private func save() {
        var arr: [[String: Any]] = []
        for it in items {
            let o: [String: Any] = ["id": it.id, "t": it.t, "kind": it.kind, "text": it.text, "paths": it.paths, "file": it.file, "src": it.src]
            arr.append(o)
        }
        if let data = try? JSONSerialization.data(withJSONObject: arr) {
            try? data.write(to: indexFile, options: .atomic)
        }
    }

    private func dropFile(_ it: Item) {
        if !it.file.isEmpty {
            try? FileManager.default.removeItem(at: dir.appendingPathComponent(it.file))
        }
    }

    /** Izbrise vse, kar je starejse od 24 ur, skupaj s shranjenimi slikami. */
    func purge() {
        let cut = Date().timeIntervalSince1970 - keep
        var kept: [Item] = []
        var changed = false
        for it in items {
            if it.t >= cut {
                kept.append(it)
            } else {
                dropFile(it)
                changed = true
            }
        }
        if changed {
            items = kept
            save()
            onChange?()
        }
    }

    func clear() {
        for it in items {
            dropFile(it)
        }
        items = []
        save()
        onChange?()
    }

    func imageURL(_ it: Item) -> URL {
        return dir.appendingPathComponent(it.file)
    }

    private func insert(_ it: Item) {
        // isto besedilo ali iste datoteke ne podvajamo, samo premaknemo na vrh
        var rest: [Item] = []
        for old in items {
            let sameText = it.kind != "image" && old.kind != "image" && old.text == it.text && old.paths == it.paths
            if sameText {
                dropFile(old)
            } else {
                rest.append(old)
            }
        }
        rest.insert(it, at: 0)
        while rest.count > maxItems {
            let last = rest.removeLast()
            dropFile(last)
        }
        items = rest
        save()
        onChange?()
    }

    /** Narek ali drugo besedilo, ki ga doda aplikacija sama. */
    func addText(_ text: String, kind: String, src: String) {
        let t = text.trimmingCharacters(in: .whitespacesAndNewlines)
        if t.isEmpty {
            return
        }
        insert(Item(id: newId(), t: Date().timeIntervalSince1970, kind: kind, text: t, paths: [], file: "", src: src))
    }

    func start() {
        if timer != nil {
            return
        }
        lastCount = NSPasteboard.general.changeCount
        timer = Timer.scheduledTimer(withTimeInterval: 0.5, repeats: true) { [weak self] _ in
            self?.tick()
        }
    }

    /** Sistem spremembe odlozisca ne javi, zato dvakrat na sekundo pogledamo stevec sprememb. */
    private func tick() {
        ticks += 1
        if ticks % 120 == 0 {
            purge()
        }
        let pb = NSPasteboard.general
        let c = pb.changeCount
        if c == lastCount {
            return
        }
        lastCount = c
        if !Cfg.clipOn {
            return
        }
        var raw: [String] = []
        for t in pb.types ?? [] {
            raw.append(t.rawValue)
        }
        // svoje zapise in gesla iz upravljalnikov gesel preskocimo
        let skip = [Clip.ownType.rawValue, "org.nspasteboard.ConcealedType", "org.nspasteboard.TransientType", "org.nspasteboard.AutoGeneratedType"]
        for s in skip where raw.contains(s) {
            return
        }
        let src = NSWorkspace.shared.frontmostApplication?.localizedName ?? ""
        let now = Date().timeIntervalSince1970

        let opts: [NSPasteboard.ReadingOptionKey: Any] = [.urlReadingFileURLsOnly: true]
        if let urls = pb.readObjects(forClasses: [NSURL.self], options: opts) as? [URL], !urls.isEmpty {
            var paths: [String] = []
            var names: [String] = []
            for u in urls {
                paths.append(u.path)
                names.append(u.lastPathComponent)
            }
            let label = names.joined(separator: ", ")
            insert(Item(id: newId(), t: now, kind: "files", text: label, paths: paths, file: "", src: src))
            return
        }
        if let s = pb.string(forType: .string) {
            let t = s.trimmingCharacters(in: .whitespacesAndNewlines)
            if !t.isEmpty && s.count <= 200_000 {
                insert(Item(id: newId(), t: now, kind: "text", text: s, paths: [], file: "", src: src))
                return
            }
        }
        let png = pb.data(forType: .png)
        let tiff = pb.data(forType: .tiff)
        if let data = png ?? tiff, data.count < 30_000_000, let rep = NSBitmapImageRep(data: data), let out = rep.representation(using: .png, properties: [:]) {
            let id = newId()
            let name = id + ".png"
            do {
                try out.write(to: dir.appendingPathComponent(name), options: .atomic)
            } catch {
                return
            }
            let label = "Slika \(rep.pixelsWide) × \(rep.pixelsHigh)"
            insert(Item(id: id, t: now, kind: "image", text: label, paths: [], file: name, src: src))
        }
    }

    private func mark(_ pb: NSPasteboard) {
        pb.addTypes([Clip.ownType], owner: nil)
        pb.setString("1", forType: Clip.ownType)
        lastCount = pb.changeCount
    }

    /** Besedilo na odlozisce, oznaceno kot nase. */
    static func own(_ text: String) {
        let pb = NSPasteboard.general
        pb.clearContents()
        pb.setString(text, forType: .string)
        Clip.shared.mark(pb)
    }

    /** Vnos iz zgodovine nazaj na odlozisce. false: slike ali datoteke ni vec. */
    func put(_ it: Item) -> Bool {
        let pb = NSPasteboard.general
        var ok = false
        if it.kind == "image" {
            if let img = NSImage(contentsOf: imageURL(it)) {
                pb.clearContents()
                ok = pb.writeObjects([img])
            }
        } else if it.kind == "files" {
            var urls: [NSURL] = []
            for p in it.paths where FileManager.default.fileExists(atPath: p) {
                urls.append(NSURL(fileURLWithPath: p))
            }
            if !urls.isEmpty {
                pb.clearContents()
                ok = pb.writeObjects(urls)
            }
        } else {
            pb.clearContents()
            ok = pb.setString(it.text, forType: .string)
        }
        if !ok {
            return false
        }
        mark(pb)
        // uporabljen vnos gre na vrh in dobi novih 24 ur
        var rest: [Item] = []
        var hit: Item?
        for old in items {
            if old.id == it.id {
                hit = old
            } else {
                rest.append(old)
            }
        }
        if var h = hit {
            h.t = Date().timeIntervalSince1970
            rest.insert(h, at: 0)
            items = rest
            save()
            onChange?()
        }
        return true
    }

    /** Ena vrstica za sezname. */
    static func line(_ it: Item, _ max: Int) -> String {
        var s = it.text.replacingOccurrences(of: "\n", with: " ").replacingOccurrences(of: "\t", with: " ")
        s = s.trimmingCharacters(in: .whitespaces)
        if s.count > max {
            s = String(s.prefix(max)) + "…"
        }
        return s
    }

    static func symbol(_ it: Item) -> String {
        if it.kind == "narek" {
            return "mic.fill"
        }
        if it.kind == "image" {
            return "photo"
        }
        if it.kind == "files" {
            return "doc"
        }
        return "doc.on.clipboard"
    }
}

// MARK: - Hitri izbor iz odlozisca

/** Plosca, ki sprejema tipke, ne da bi aplikacija prisla v ospredje. Tako vpis gre v aplikacijo, kjer pises. */
final class KeyPanel: NSPanel {
    override var canBecomeKey: Bool {
        return true
    }
}

final class ClipListView: NSView {
    var items: [Clip.Item] = []
    var sel = 0
    var top = 0
    let rowH: CGFloat = 36
    let rows = 9
    var onPick: ((Int) -> Void)?
    private var thumbs: [String: NSImage] = [:]

    override var isFlipped: Bool {
        return true
    }

    override func acceptsFirstMouse(for event: NSEvent?) -> Bool {
        return true
    }

    override func mouseDown(with event: NSEvent) {
        let p = convert(event.locationInWindow, from: nil)
        let i = top + Int(p.y / rowH)
        if i >= 0 && i < items.count {
            onPick?(i)
        }
    }

    private func thumb(_ it: Clip.Item) -> NSImage? {
        if let t = thumbs[it.id] {
            return t
        }
        guard let img = NSImage(contentsOf: Clip.shared.imageURL(it)) else {
            return nil
        }
        thumbs[it.id] = img
        return img
    }

    override func draw(_ dirtyRect: NSRect) {
        let w = bounds.width
        if items.isEmpty {
            let attrs: [NSAttributedString.Key: Any] = [
                .font: NSFont.systemFont(ofSize: 13),
                .foregroundColor: NSColor(white: 1, alpha: 0.5)
            ]
            ("Ni vnosov." as NSString).draw(at: NSPoint(x: 12, y: 12), withAttributes: attrs)
            return
        }
        let para = NSMutableParagraphStyle()
        para.lineBreakMode = .byTruncatingTail
        let dark = NSColor(srgbRed: 0.04, green: 0.17, blue: 0.18, alpha: 1)
        for r in 0..<rows {
            let idx = top + r
            if idx >= items.count {
                break
            }
            let it = items[idx]
            let y: CGFloat = CGFloat(r) * rowH
            let selected = idx == sel
            if selected {
                K.teal.setFill()
                NSBezierPath(roundedRect: NSRect(x: 0, y: y, width: w, height: rowH - 2), xRadius: 9, yRadius: 9).fill()
            }
            let main: NSColor = selected ? dark : NSColor.white
            let dim: NSColor = selected ? dark.withAlphaComponent(0.7) : NSColor(white: 1, alpha: 0.45)

            // ikona ali slicica
            let iconRect = NSRect(x: 10, y: y + 5, width: 24, height: 24)
            if it.kind == "image", let img = thumb(it) {
                img.draw(in: iconRect, from: NSRect.zero, operation: .sourceOver, fraction: 1, respectFlipped: true, hints: nil)
            } else if let sym = NSImage(systemSymbolName: Clip.symbol(it), accessibilityDescription: nil) {
                let cfg = NSImage.SymbolConfiguration(paletteColors: [dim])
                let tinted = sym.withSymbolConfiguration(cfg) ?? sym
                let s = tinted.size
                let scale: CGFloat = min(16 / max(s.width, 1), 16 / max(s.height, 1))
                let dw: CGFloat = s.width * scale
                let dh: CGFloat = s.height * scale
                let ir = NSRect(x: 22 - dw / 2, y: y + 17 - dh / 2, width: dw, height: dh)
                tinted.draw(in: ir, from: NSRect.zero, operation: .sourceOver, fraction: 1, respectFlipped: true, hints: nil)
            }

            let textAttrs: [NSAttributedString.Key: Any] = [
                .font: NSFont.systemFont(ofSize: 13.5),
                .foregroundColor: main,
                .paragraphStyle: para
            ]
            let label = Clip.line(it, 160) as NSString
            label.draw(in: NSRect(x: 44, y: y + 8, width: w - 44 - 150, height: 18), withAttributes: textAttrs)

            let smallAttrs: [NSAttributedString.Key: Any] = [
                .font: NSFont.systemFont(ofSize: 11),
                .foregroundColor: dim,
                .paragraphStyle: para
            ]
            let src = it.src as NSString
            let sw: CGFloat = min(88, src.size(withAttributes: smallAttrs).width)
            src.draw(in: NSRect(x: w - 54 - sw, y: y + 10, width: sw, height: 15), withAttributes: smallAttrs)

            let key = "⌘\(r + 1)" as NSString
            key.draw(at: NSPoint(x: w - 40, y: y + 10), withAttributes: smallAttrs)
        }
    }
}

final class ClipPicker: NSObject, NSWindowDelegate {
    private let w: CGFloat = 540
    private let h: CGFloat = 412
    private let panel: KeyPanel
    private let glass = NSVisualEffectView(frame: NSRect(x: 0, y: 0, width: 540, height: 412))
    private let edge = NSView(frame: NSRect(x: 0, y: 0, width: 540, height: 412))
    private let queryLabel = NSTextField(labelWithString: "")
    private let listView = ClipListView(frame: NSRect(x: 10, y: 34, width: 520, height: 324))
    private var monitor: Any?
    private var query = ""
    var onChoose: ((Clip.Item) -> Void)?
    /** Shift+Enter: vpisi in pusti izbor odprt. Drugi podatek pove, ali je to prvi vnos v tem odprtju. */
    var onStay: ((Clip.Item, Bool) -> Void)?
    private var stayCount = 0
    private var holding = false
    // cas zadnjega Shift+Enter: kratek cas po njem izgubljen fokus ne zapre izbora
    private var lastStay = Date.distantPast

    var isOpen: Bool {
        return panel.isVisible || holding
    }

    override init() {
        panel = KeyPanel(contentRect: NSRect(x: 0, y: 0, width: 540, height: 412), styleMask: [.borderless, .nonactivatingPanel], backing: .buffered, defer: false)
        super.init()
        panel.isOpaque = false
        panel.backgroundColor = NSColor.clear
        panel.level = .statusBar
        panel.hasShadow = true
        panel.hidesOnDeactivate = false
        panel.collectionBehavior = [.canJoinAllSpaces, .fullScreenAuxiliary, .stationary]
        panel.appearance = NSAppearance(named: .vibrantDark)
        panel.delegate = self

        glass.material = .hudWindow
        glass.blendingMode = .behindWindow
        glass.state = .active
        glass.maskImage = Hud.roundedMask(20)
        glass.alphaValue = 0.86

        edge.wantsLayer = true
        edge.layer?.cornerRadius = 20
        edge.layer?.borderWidth = 1
        edge.layer?.borderColor = NSColor(white: 1, alpha: 0.22).cgColor
        edge.layer?.backgroundColor = NSColor(white: 1, alpha: 0.03).cgColor

        let searchBg = NSView(frame: NSRect(x: 10, y: h - 44, width: w - 20, height: 34))
        searchBg.wantsLayer = true
        searchBg.layer?.cornerRadius = 10
        searchBg.layer?.backgroundColor = NSColor(white: 1, alpha: 0.08).cgColor

        queryLabel.frame = NSRect(x: 22, y: h - 38, width: w - 44, height: 20)
        queryLabel.font = NSFont.systemFont(ofSize: 14)
        queryLabel.lineBreakMode = .byTruncatingHead

        let foot = NSTextField(labelWithString: "↑ ↓ izberi,  Enter vpiši,  ⇧Enter vpiši in ostani,  Esc zapri,  ⌘1 do ⌘9")
        foot.frame = NSRect(x: 20, y: 10, width: w - 40, height: 16)
        foot.font = NSFont.systemFont(ofSize: 11)
        foot.textColor = NSColor(white: 1, alpha: 0.45)

        listView.onPick = { [weak self] i in
            self?.choose(i)
        }

        let root = NSView(frame: NSRect(x: 0, y: 0, width: w, height: h))
        root.addSubview(glass)
        root.addSubview(edge)
        root.addSubview(searchBg)
        root.addSubview(queryLabel)
        root.addSubview(listView)
        root.addSubview(foot)
        panel.contentView = root
    }

    private func reload() {
        let all = Clip.shared.items
        if query.isEmpty {
            listView.items = all
            queryLabel.stringValue = "Išči po odložišču ..."
            queryLabel.textColor = NSColor(white: 1, alpha: 0.4)
        } else {
            let q = query.lowercased()
            listView.items = all.filter { $0.text.lowercased().contains(q) }
            queryLabel.stringValue = query
            queryLabel.textColor = NSColor.white
        }
        listView.sel = 0
        listView.top = 0
        listView.needsDisplay = true
    }

    func open() {
        query = ""
        stayCount = 0
        holding = false
        reload()
        if let s = Hud.targetScreen() {
            let f = s.visibleFrame
            panel.setFrameOrigin(NSPoint(x: f.midX - w / 2, y: f.midY - h / 2 + 40))
        }
        panel.alphaValue = 1
        panel.makeKeyAndOrderFront(nil)
        panel.invalidateShadow()
        if monitor == nil {
            monitor = NSEvent.addLocalMonitorForEvents(matching: [.keyDown]) { [weak self] e in
                guard let s = self, s.panel.isVisible else {
                    return e
                }
                s.key(e)
                return nil
            }
        }
    }

    func close() {
        if let m = monitor {
            NSEvent.removeMonitor(m)
            monitor = nil
        }
        holding = false
        panel.orderOut(nil)
    }

    func windowDidResignKey(_ notification: Notification) {
        if holding {
            return
        }
        // Takoj po Shift+Enter si fokus vcasih vzame aplikacija, v katero smo vpisali.
        // Takrat izbora ne zapremo, ampak si fokus vzamemo nazaj.
        if Date().timeIntervalSince(lastStay) < 1.6 {
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.12) { [weak self] in
                self?.regainKey(2)
            }
            return
        }
        close()
    }

    /** Plosco znova naredi aktivno za tipke. tries: koliko poskusov se ostane. */
    private func regainKey(_ tries: Int) {
        if monitor == nil {
            return
        }
        if !panel.isVisible {
            panel.orderFrontRegardless()
        }
        panel.makeKeyAndOrderFront(nil)
        if tries > 0 {
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.15) { [weak self] in
                guard let s = self, s.monitor != nil, !s.panel.isKeyWindow else {
                    return
                }
                s.regainKey(tries - 1)
            }
        }
    }

    /** Vpise izbrani vnos in izbor vrne na zaslon. Plosca se za hip umakne, da tipke dobi aplikacija pod njo. */
    private func stay(_ i: Int) {
        if holding || i < 0 || i >= listView.items.count {
            return
        }
        let it = listView.items[i]
        let first = stayCount == 0
        stayCount += 1
        holding = true
        lastStay = Date()
        panel.orderOut(nil)
        onStay?(it, first)
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.45) { [weak self] in
            guard let s = self, s.holding else {
                return
            }
            s.lastStay = Date()
            s.holding = false
            s.regainKey(3)
        }
    }

    private func move(_ d: Int) {
        let n = listView.items.count
        if n == 0 {
            return
        }
        var s = listView.sel + d
        if s < 0 {
            s = 0
        }
        if s > n - 1 {
            s = n - 1
        }
        listView.sel = s
        if s < listView.top {
            listView.top = s
        }
        if s >= listView.top + listView.rows {
            listView.top = s - listView.rows + 1
        }
        listView.needsDisplay = true
    }

    private func choose(_ i: Int) {
        if i < 0 || i >= listView.items.count {
            return
        }
        let it = listView.items[i]
        close()
        onChoose?(it)
    }

    private func key(_ e: NSEvent) {
        let code = Int(e.keyCode)
        if code == kVK_Escape {
            close()
            return
        }
        if code == kVK_DownArrow {
            move(1)
            return
        }
        if code == kVK_UpArrow {
            move(-1)
            return
        }
        if code == kVK_Return || code == kVK_ANSI_KeypadEnter {
            if e.modifierFlags.contains(.shift) {
                stay(listView.sel)
            } else {
                choose(listView.sel)
            }
            return
        }
        if code == kVK_Delete {
            if !query.isEmpty {
                query.removeLast()
                reload()
            }
            return
        }
        let flags = e.modifierFlags
        if flags.contains(.command) {
            let ch = e.charactersIgnoringModifiers ?? ""
            if let n = Int(ch), n >= 1, n <= 9 {
                choose(listView.top + n - 1)
            }
            return
        }
        if flags.contains(.control) {
            return
        }
        let s = e.characters ?? ""
        if let u = s.unicodeScalars.first, u.value >= 32, u.value != 127, u.value < 0xF700 {
            query += s
            reload()
        }
    }
}

// MARK: - Posodobitev aplikacije iz GitHuba

final class MacUpdater {
    private static let api = "https://api.github.com/repos/ggracel/Foqs.-diktat/releases/tags/mac-latest"
    private static let zip = "https://github.com/ggracel/Foqs.-diktat/releases/download/mac-latest/foqs-diktat-mac.zip"

    static var currentBuild: Int {
        let s = (Bundle.main.infoDictionary?["CFBundleVersion"] as? String) ?? "0"
        return Int(s) ?? 0
    }

    /** Stevilka zadnje gradnje na GitHubu. 0: ni slo. */
    static func latestBuild(_ done: @escaping (Int) -> Void) {
        guard let u = URL(string: api) else {
            done(0)
            return
        }
        var r = URLRequest(url: u)
        r.timeoutInterval = 12
        r.cachePolicy = .reloadIgnoringLocalCacheData
        r.setValue("application/vnd.github+json", forHTTPHeaderField: "Accept")
        let task = URLSession.shared.dataTask(with: r) { data, _, _ in
            var n = 0
            if let data = data, let any = try? JSONSerialization.jsonObject(with: data), let o = any as? [String: Any], let name = o["name"] as? String {
                // ime izdaje: "foqs. diktat za Mac (build 12)"
                if let range = name.range(of: "build ") {
                    let digits = name[range.upperBound...].prefix(while: { $0.isNumber })
                    n = Int(String(digits)) ?? 0
                }
            }
            DispatchQueue.main.async {
                done(n)
            }
        }
        task.resume()
    }

    /** Prenese novo razlicico, zamenja aplikacijo in jo zazene znova. */
    static func install(progress: @escaping (String) -> Void, fail: @escaping (String) -> Void) {
        let appPath = Bundle.main.bundlePath
        let parent = (appPath as NSString).deletingLastPathComponent
        if !appPath.hasSuffix(".app") || appPath.contains("/AppTranslocation/") || !FileManager.default.isWritableFile(atPath: parent) {
            fail("Aplikacijo najprej premakni v Applications in jo odpri od tam.")
            return
        }
        guard let u = URL(string: zip) else {
            fail("Napaka naslova.")
            return
        }
        progress("Prenašam posodobitev ...")
        var r = URLRequest(url: u)
        r.cachePolicy = .reloadIgnoringLocalCacheData
        let task = URLSession.shared.downloadTask(with: r) { tmp, resp, err in
            let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
            guard let tmp = tmp, err == nil, code == 200 else {
                DispatchQueue.main.async {
                    fail("Prenos ni uspel. Poskusi znova.")
                }
                return
            }
            let fm = FileManager.default
            let dir = fm.temporaryDirectory.appendingPathComponent("foqs-diktat-update-" + String(Int(Date().timeIntervalSince1970)))
            var newPath = ""
            do {
                try fm.createDirectory(at: dir, withIntermediateDirectories: true)
                let zipFile = dir.appendingPathComponent("app.zip")
                try fm.moveItem(at: tmp, to: zipFile)
                let p = Process()
                p.executableURL = URL(fileURLWithPath: "/usr/bin/ditto")
                p.arguments = ["-x", "-k", zipFile.path, dir.path]
                try p.run()
                p.waitUntilExit()
                let newApp = dir.appendingPathComponent("foqs. diktat.app")
                if p.terminationStatus == 0 && fm.fileExists(atPath: newApp.path) {
                    newPath = newApp.path
                }
            } catch {
                newPath = ""
            }
            let readyPath = newPath
            DispatchQueue.main.async {
                if readyPath.isEmpty {
                    fail("Posodobitve ni bilo mogoče razpakirati.")
                    return
                }
                progress("Nameščam. Aplikacija se bo zagnala znova ...")
                // Zamenjavo naredi locen ukaz, ki pocaka, da se aplikacija zapre.
                let sh = Process()
                sh.executableURL = URL(fileURLWithPath: "/bin/sh")
                sh.arguments = ["-c", "sleep 1; rm -rf \"$1\"; mv \"$2\" \"$1\"; open \"$1\"", "sh", appPath, readyPath]
                do {
                    try sh.run()
                } catch {
                    fail("Namestitev ni uspela.")
                    return
                }
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.3) {
                    NSApp.terminate(nil)
                }
            }
        }
        task.resume()
    }
}

// MARK: - Glavno okno: gumb, stanje, sprotno besedilo, dovoljenja

final class MainWindow: NSObject {
    private var window: NSWindow?
    private let micBtn = NSButton(frame: NSRect(x: 182, y: 440, width: 96, height: 96))
    private let status = NSTextField(labelWithString: "")
    private let hint = NSTextField(labelWithString: "")
    private let account = NSTextField(labelWithString: "")
    private let textView = NSTextView(frame: NSRect(x: 0, y: 0, width: 396, height: 240))
    private let permMic = NSTextField(labelWithString: "")
    private let permAx = NSTextField(labelWithString: "")
    private let permMicBtn = NSButton(frame: NSRect(x: 336, y: 44, width: 100, height: 26))
    private let permAxBtn = NSButton(frame: NSRect(x: 336, y: 14, width: 100, height: 26))
    private var timer: Timer?
    private let updBtn = NSButton(frame: NSRect(x: 222, y: 84, width: 104, height: 28))
    private var newBuild = 0

    private let tabs = NSSegmentedControl(labels: ["Narek", "Zgodovina", "Poraba"], trackingMode: .selectOne, target: nil, action: nil)
    private let pageMain = NSView(frame: NSRect(x: 0, y: 0, width: 460, height: 548))
    private let pageHist = NSView(frame: NSRect(x: 0, y: 0, width: 460, height: 548))
    private let pageUsage = NSView(frame: NSRect(x: 0, y: 0, width: 460, height: 548))
    private let busyHost = NSView(frame: NSRect(x: 170, y: 428, width: 120, height: 120))
    private var busySpin: CALayer?
    private let histView = NSTextView(frame: NSRect(x: 0, y: 0, width: 396, height: 440))
    private let periodSeg = NSSegmentedControl(labels: ["7 dni", "30 dni", "90 dni"], trackingMode: .selectOne, target: nil, action: nil)
    private let useBig = NSTextField(labelWithString: "")
    private let useSub = NSTextField(labelWithString: "")
    private let useMonth = NSTextField(labelWithString: "")
    private let chart = BarChart(frame: NSRect(x: 24, y: 214, width: 412, height: 212))
    private let adminBox = NSView(frame: NSRect(x: 0, y: 0, width: 460, height: 172))
    private let costLabel = NSTextField(labelWithString: "")
    private let leftLabel = NSTextField(labelWithString: "")
    private let balField = NSTextField(frame: NSRect(x: 24, y: 80, width: 110, height: 24))

    var onMic: (() -> Void)?
    var onSettings: (() -> Void)?
    var onAskAx: (() -> Void)?

    var isVisible: Bool {
        return window?.isVisible ?? false
    }

    private func plainButton(_ title: String, _ frame: NSRect, _ sel: Selector) -> NSButton {
        let b = NSButton(frame: frame)
        b.title = title
        b.bezelStyle = .rounded
        b.target = self
        b.action = sel
        return b
    }

    private func build() {
        let w = NSWindow(contentRect: NSRect(x: 0, y: 0, width: 460, height: 640), styleMask: [.titled, .closable, .miniaturizable], backing: .buffered, defer: false)
        w.title = "foqs. diktat (build " + String(MacUpdater.currentBuild) + ")"
        w.isReleasedWhenClosed = false
        w.appearance = NSAppearance(named: .darkAqua)
        w.backgroundColor = K.ink
        let v = NSView(frame: NSRect(x: 0, y: 0, width: 460, height: 640))

        let title = NSTextField(labelWithString: "foqs. diktat")
        title.frame = NSRect(x: 24, y: 598, width: 200, height: 26)
        title.font = NSFont.systemFont(ofSize: 19, weight: .bold)
        title.textColor = NSColor.white
        v.addSubview(title)

        account.frame = NSRect(x: 200, y: 602, width: 236, height: 16)
        account.alignment = .right
        account.font = NSFont.systemFont(ofSize: 11.5)
        account.textColor = NSColor(white: 1, alpha: 0.5)
        account.lineBreakMode = .byTruncatingMiddle
        v.addSubview(account)

        tabs.frame = NSRect(x: 22, y: 556, width: 416, height: 28)
        tabs.selectedSegment = 0
        tabs.target = self
        tabs.action = #selector(pickTab)
        v.addSubview(tabs)
        v.addSubview(pageMain)
        v.addSubview(pageHist)
        v.addSubview(pageUsage)
        pageHist.isHidden = true
        pageUsage.isHidden = true

        // obroci za gumbom, vidni samo med urejanjem
        busyHost.wantsLayer = true
        busyHost.isHidden = true
        let sp = Spin.make(size: 120, color: K.teal, line: 2.2, step: 5)
        busyHost.layer?.addSublayer(sp)
        busySpin = sp
        pageMain.addSubview(busyHost)

        micBtn.title = ""
        micBtn.isBordered = false
        micBtn.wantsLayer = true
        micBtn.layer?.cornerRadius = 48
        micBtn.layer?.backgroundColor = K.teal.cgColor
        if let img = NSImage(systemSymbolName: "mic.fill", accessibilityDescription: "Narek") {
            let cfg = NSImage.SymbolConfiguration(pointSize: 34, weight: .semibold)
            micBtn.image = img.withSymbolConfiguration(cfg) ?? img
            micBtn.contentTintColor = NSColor(srgbRed: 0.04, green: 0.17, blue: 0.18, alpha: 1)
        } else {
            micBtn.title = "MIC"
        }
        micBtn.target = self
        micBtn.action = #selector(tapMic)
        pageMain.addSubview(micBtn)

        status.frame = NSRect(x: 24, y: 402, width: 412, height: 22)
        status.alignment = .center
        status.font = NSFont.systemFont(ofSize: 14.5, weight: .semibold)
        status.textColor = NSColor.white
        status.lineBreakMode = .byTruncatingTail
        pageMain.addSubview(status)

        hint.frame = NSRect(x: 24, y: 380, width: 412, height: 16)
        hint.alignment = .center
        hint.font = NSFont.systemFont(ofSize: 11.5)
        hint.textColor = NSColor(white: 1, alpha: 0.5)
        pageMain.addSubview(hint)

        let scroll = NSScrollView(frame: NSRect(x: 24, y: 122, width: 412, height: 246))
        scroll.hasVerticalScroller = true
        scroll.drawsBackground = false
        scroll.wantsLayer = true
        scroll.layer?.cornerRadius = 14
        scroll.layer?.backgroundColor = NSColor(white: 1, alpha: 0.06).cgColor
        scroll.layer?.borderWidth = 1
        scroll.layer?.borderColor = NSColor(white: 1, alpha: 0.10).cgColor
        textView.isEditable = false
        textView.isSelectable = true
        textView.drawsBackground = false
        textView.font = NSFont.systemFont(ofSize: 15)
        textView.textColor = NSColor.white
        textView.textContainerInset = NSSize(width: 10, height: 12)
        textView.isVerticallyResizable = true
        textView.autoresizingMask = [.width]
        scroll.documentView = textView
        pageMain.addSubview(scroll)

        pageMain.addSubview(plainButton("Kopiraj", NSRect(x: 22, y: 84, width: 96, height: 28), #selector(copyText)))
        pageMain.addSubview(plainButton("Počisti", NSRect(x: 122, y: 84, width: 96, height: 28), #selector(clearText)))
        pageMain.addSubview(plainButton("Nastavitve", NSRect(x: 330, y: 84, width: 108, height: 28), #selector(tapSettings)))
        updBtn.title = "Posodobitve"
        updBtn.bezelStyle = .rounded
        updBtn.target = self
        updBtn.action = #selector(tapUpdate)
        pageMain.addSubview(updBtn)

        permMic.frame = NSRect(x: 24, y: 48, width: 306, height: 18)
        permMic.font = NSFont.systemFont(ofSize: 12)
        pageMain.addSubview(permMic)
        permAx.frame = NSRect(x: 24, y: 18, width: 306, height: 18)
        permAx.font = NSFont.systemFont(ofSize: 12)
        pageMain.addSubview(permAx)

        permMicBtn.title = "Dovoli"
        permMicBtn.bezelStyle = .rounded
        permMicBtn.target = self
        permMicBtn.action = #selector(tapPermMic)
        pageMain.addSubview(permMicBtn)
        permAxBtn.title = "Dovoli"
        permAxBtn.bezelStyle = .rounded
        permAxBtn.target = self
        permAxBtn.action = #selector(tapPermAx)
        pageMain.addSubview(permAxBtn)


        buildHistory()
        buildUsage()
        periodSeg.target = self
        periodSeg.action = #selector(pickPeriod)
        History.shared.onChange = { [weak self] in
            self?.renderHistory()
        }

        w.contentView = v
        window = w
    }

    private func note(_ m: String, _ isError: Bool) {
        status.stringValue = m
        status.textColor = isError ? NSColor.systemRed : NSColor.white
    }

    /** Prvi klik preveri, ali je nova razlicica. Ce je, drugi klik jo namesti. */
    @objc private func tapUpdate() {
        if newBuild > MacUpdater.currentBuild {
            updBtn.isEnabled = false
            MacUpdater.install(progress: { [weak self] m in
                self?.note(m, false)
            }, fail: { [weak self] m in
                self?.updBtn.isEnabled = true
                self?.note(m, true)
            })
            return
        }
        note("Preverjam posodobitve ...", false)
        checkUpdate(quiet: false)
    }

    private func checkUpdate(quiet: Bool) {
        MacUpdater.latestBuild { [weak self] n in
            guard let s = self else {
                return
            }
            if n > MacUpdater.currentBuild {
                s.newBuild = n
                s.updBtn.title = "Namesti \(n)"
                s.note("Na voljo je build \(n). Klikni Namesti.", false)
            } else if !quiet {
                if n == 0 {
                    s.note("Posodobitev ni bilo mogoče preveriti.", true)
                } else {
                    let cur: Int = MacUpdater.currentBuild
                    s.note("Imaš zadnjo različico (build \(cur)).", false)
                }
            }
        }
    }

    // ---------------------------------------------------------------- zavihki

    @objc private func pickTab() {
        showTab(tabs.selectedSegment)
    }

    private func showTab(_ i: Int) {
        pageMain.isHidden = i != 0
        pageHist.isHidden = i != 1
        pageUsage.isHidden = i != 2
        if i == 1 {
            renderHistory()
        }
        if i == 2 {
            loadUsage()
        }
    }

    /** Obroci okoli gumba, dokler streznik ureja besedilo. */
    func setBusy(_ on: Bool) {
        if window == nil {
            return
        }
        busyHost.isHidden = !on
        if let s = busySpin {
            Spin.run(s, on: on)
        }
    }

    // ---------------------------------------------------------------- zgodovina

    private func buildHistory() {
        let note = NSTextField(labelWithString: "Zadnjih 24 ur. Shranjeno samo na tem Macu, starejše se izbriše samo.")
        note.frame = NSRect(x: 24, y: 520, width: 412, height: 16)
        note.font = NSFont.systemFont(ofSize: 11.5)
        note.textColor = NSColor(white: 1, alpha: 0.5)
        pageHist.addSubview(note)

        let scroll = NSScrollView(frame: NSRect(x: 24, y: 62, width: 412, height: 448))
        scroll.hasVerticalScroller = true
        scroll.drawsBackground = false
        scroll.wantsLayer = true
        scroll.layer?.cornerRadius = 14
        scroll.layer?.backgroundColor = NSColor(white: 1, alpha: 0.06).cgColor
        scroll.layer?.borderWidth = 1
        scroll.layer?.borderColor = NSColor(white: 1, alpha: 0.10).cgColor
        histView.isEditable = false
        histView.isSelectable = true
        histView.drawsBackground = false
        histView.textContainerInset = NSSize(width: 10, height: 12)
        histView.isVerticallyResizable = true
        histView.autoresizingMask = [.width]
        scroll.documentView = histView
        pageHist.addSubview(scroll)

        pageHist.addSubview(plainButton("Kopiraj zadnje", NSRect(x: 22, y: 20, width: 130, height: 28), #selector(copyLast)))
        pageHist.addSubview(plainButton("Počisti zgodovino", NSRect(x: 156, y: 20, width: 150, height: 28), #selector(clearHistory)))
    }

    private func renderHistory() {
        if window == nil || pageHist.isHidden {
            return
        }
        let out = NSMutableAttributedString()
        let items = History.shared.items.reversed()
        if items.isEmpty {
            out.append(NSAttributedString(string: "V zadnjih 24 urah še ni narekov.", attributes: [
                .font: NSFont.systemFont(ofSize: 14),
                .foregroundColor: NSColor(white: 1, alpha: 0.5)
            ]))
        }
        let tf = DateFormatter()
        tf.dateFormat = "HH:mm"
        let cal = Calendar.current
        for it in items {
            let date = Date(timeIntervalSince1970: it.t)
            let day = cal.isDateInToday(date) ? "Danes" : "Včeraj"
            let clock: String = tf.string(from: date)
            let head: String = "\(day) \(clock)\n"
            out.append(NSAttributedString(string: head, attributes: [
                .font: NSFont.systemFont(ofSize: 11.5, weight: .semibold),
                .foregroundColor: K.teal
            ]))
            let bodyText: String = it.text + "\n\n"
            out.append(NSAttributedString(string: bodyText, attributes: [
                .font: NSFont.systemFont(ofSize: 14.5),
                .foregroundColor: NSColor.white
            ]))
        }
        histView.textStorage?.setAttributedString(out)
    }

    @objc private func copyLast() {
        guard let last = History.shared.items.last else {
            return
        }
        let pb = NSPasteboard.general
        Clip.own(last.text)
    }

    @objc private func clearHistory() {
        History.shared.clear()
        renderHistory()
    }

    // ---------------------------------------------------------------- poraba

    private func smallLabel(_ y: CGFloat, _ size: CGFloat, _ alpha: CGFloat) -> NSTextField {
        let t = NSTextField(labelWithString: "")
        t.frame = NSRect(x: 24, y: y, width: 412, height: size + 6)
        t.font = NSFont.systemFont(ofSize: size)
        t.textColor = NSColor(white: 1, alpha: alpha)
        t.lineBreakMode = .byTruncatingTail
        return t
    }

    private func buildUsage() {
        periodSeg.frame = NSRect(x: 22, y: 508, width: 260, height: 26)
        periodSeg.selectedSegment = 1
        pageUsage.addSubview(periodSeg)

        useBig.frame = NSRect(x: 24, y: 462, width: 412, height: 32)
        useBig.font = NSFont.systemFont(ofSize: 25, weight: .bold)
        useBig.textColor = NSColor.white
        pageUsage.addSubview(useBig)

        useSub.frame = NSRect(x: 24, y: 440, width: 412, height: 18)
        useSub.font = NSFont.systemFont(ofSize: 12.5)
        useSub.textColor = NSColor(white: 1, alpha: 0.6)
        pageUsage.addSubview(useSub)

        chart.frame = NSRect(x: 24, y: 214, width: 412, height: 212)
        pageUsage.addSubview(chart)

        useMonth.frame = NSRect(x: 24, y: 182, width: 412, height: 18)
        useMonth.font = NSFont.systemFont(ofSize: 12.5)
        useMonth.textColor = NSColor(white: 1, alpha: 0.8)
        pageUsage.addSubview(useMonth)

        // Spodnji del vidi samo lastnik: ocena stroska in stanje na Soniox racunu.
        adminBox.frame = NSRect(x: 0, y: 0, width: 460, height: 172)
        adminBox.isHidden = true
        let line = NSView(frame: NSRect(x: 24, y: 168, width: 412, height: 1))
        line.wantsLayer = true
        line.layer?.backgroundColor = NSColor(white: 1, alpha: 0.10).cgColor
        adminBox.addSubview(line)

        costLabel.frame = NSRect(x: 24, y: 138, width: 412, height: 18)
        costLabel.font = NSFont.systemFont(ofSize: 12.5)
        costLabel.textColor = NSColor(white: 1, alpha: 0.85)
        adminBox.addSubview(costLabel)

        let cap = NSTextField(labelWithString: "Stanje na Soniox računu v $ (prepiši iz Soniox konzole)")
        cap.frame = NSRect(x: 24, y: 110, width: 412, height: 16)
        cap.font = NSFont.systemFont(ofSize: 11.5)
        cap.textColor = NSColor(white: 1, alpha: 0.5)
        adminBox.addSubview(cap)

        balField.frame = NSRect(x: 24, y: 80, width: 110, height: 24)
        balField.placeholderString = "npr. 9,50"
        adminBox.addSubview(balField)
        adminBox.addSubview(plainButton("Shrani", NSRect(x: 140, y: 78, width: 86, height: 28), #selector(saveBalance)))

        leftLabel.frame = NSRect(x: 24, y: 50, width: 412, height: 20)
        leftLabel.font = NSFont.systemFont(ofSize: 13.5, weight: .semibold)
        leftLabel.textColor = K.teal
        adminBox.addSubview(leftLabel)

        let fine = NSTextField(wrappingLabelWithString: "Ocena: sekunde govora vseh uporabnikov krat 0,12 $ na uro. Soniox stanja ne javlja, zato je pravo stanje samo v Soniox konzoli.")
        fine.frame = NSRect(x: 24, y: 10, width: 412, height: 32)
        fine.font = NSFont.systemFont(ofSize: 11)
        fine.textColor = NSColor(white: 1, alpha: 0.42)
        adminBox.addSubview(fine)
        pageUsage.addSubview(adminBox)
    }

    private func fmtTime(_ seconds: Double) -> String {
        let s = Int(seconds)
        if s < 60 {
            return String(s) + " s"
        }
        if s < 3600 {
            return String(s / 60) + " min"
        }
        let h: Int = s / 3600
        let m: Int = (s % 3600) / 60
        return "\(h) h \(m) min"
    }

    private func fmtMoney(_ v: Double) -> String {
        let fmt: String = v < 1 ? "%.3f" : "%.2f"
        let num: String = String(format: fmt, v)
        return num.replacingOccurrences(of: ".", with: ",") + " $"
    }

    private var periodDays: Int {
        let i = periodSeg.selectedSegment
        return i == 0 ? 7 : (i == 2 ? 90 : 30)
    }

    @objc private func pickPeriod() {
        loadUsage()
    }

    @objc private func saveBalance() {
        let raw = balField.stringValue.replacingOccurrences(of: ",", with: ".").trimmingCharacters(in: .whitespaces)
        guard let v = Double(raw), v >= 0 else {
            leftLabel.stringValue = "Vpiši številko, npr. 9,50."
            return
        }
        let df = DateFormatter()
        df.dateFormat = "yyyy-MM-dd"
        UserDefaults.standard.set(v, forKey: "balance")
        UserDefaults.standard.set(df.string(from: Date()), forKey: "balanceDay")
        loadUsage()
    }

    /** Poraba pride s streznika: samo sekunde in stevilo narekov po dnevih, s telefona in Maca skupaj. */
    private func loadUsage() {
        if window == nil {
            return
        }
        if !Account.shared.loggedIn {
            useBig.stringValue = "Nisi prijavljen"
            useSub.stringValue = ""
            return
        }
        let n = periodDays
        let ud = UserDefaults.standard
        var body: [String: Any] = ["days": 90]
        let balDay = ud.string(forKey: "balanceDay") ?? ""
        if !balDay.isEmpty {
            body["since"] = balDay
        }
        if chart.values.isEmpty {
            useBig.stringValue = "Nalagam ..."
            useSub.stringValue = ""
        }
        Account.shared.call(body, fn: "diktat-poraba") { [weak self] code, o in
            guard let s = self else {
                return
            }
            if code != 200 {
                s.useBig.stringValue = "Porabe ni bilo mogoče naložiti"
                if code == 0 {
                    s.useSub.stringValue = "Preveri internet."
                } else {
                    s.useSub.stringValue = "Napaka strežnika (\(code))."
                }
                return
            }
            let df = DateFormatter()
            df.dateFormat = "yyyy-MM-dd"
            let cal = Calendar.current
            let today = Date()

            func table(_ key: String) -> [String: (Double, Int)] {
                var t: [String: (Double, Int)] = [:]
                if let rows = o[key] as? [[String: Any]] {
                    for r in rows {
                        if let day = r["day"] as? String {
                            let sec = (r["seconds"] as? Double) ?? 0
                            let ses = (r["sessions"] as? Int) ?? 0
                            t[day] = (sec, ses)
                        }
                    }
                }
                return t
            }
            let mine = table("days")
            var values: [Double] = []
            var total = 0.0
            var sessions = 0
            for back in stride(from: n - 1, through: 0, by: -1) {
                let date = cal.date(byAdding: .day, value: -back, to: today) ?? today
                let v = mine[df.string(from: date)]
                values.append(v?.0 ?? 0)
                total += v?.0 ?? 0
                sessions += v?.1 ?? 0
            }
            let before: Int = n - 1
            s.chart.leftLabel = "pred \(before) dnevi"
            let peak: Double = values.max() ?? 0
            let peakText: String = s.fmtTime(peak)
            s.chart.topLabel = "največ v enem dnevu: \(peakText)"
            s.chart.values = values
            s.useBig.stringValue = s.fmtTime(total)
            let todaySec: Double = values.last ?? 0
            let todayText: String = s.fmtTime(todaySec)
            s.useSub.stringValue = "govora v zadnjih \(n) dneh, narekov: \(sessions), danes: \(todayText)"

            // ta mesec
            let monthKey = String(df.string(from: today).prefix(7))
            var month = 0.0
            for (day, v) in mine where day.hasPrefix(monthKey) {
                month += v.0
            }
            let monthText: String = s.fmtTime(month)
            var mtext: String = "Ta mesec: \(monthText)"
            if let lim = o["limit_seconds"] as? Double, lim > 0 {
                let limText: String = s.fmtTime(lim)
                mtext = "Ta mesec: \(monthText) od \(limText)"
            }
            s.useMonth.stringValue = mtext

            // samo lastnik: strosek in stanje
            let admin = (o["is_admin"] as? Bool) == true
            s.adminBox.isHidden = !admin
            if !admin {
                return
            }
            let all = table("all_days")
            var allTotal = 0.0
            for back in 0..<n {
                let date = cal.date(byAdding: .day, value: -back, to: today) ?? today
                allTotal += all[df.string(from: date)]?.0 ?? 0
            }
            let allCost: Double = allTotal / 3600.0 * 0.12
            let allTimeText: String = s.fmtTime(allTotal)
            let allCostText: String = s.fmtMoney(allCost)
            s.costLabel.stringValue = "Vsi uporabniki v \(n) dneh: \(allTimeText), ocena stroška \(allCostText)"
            if ud.object(forKey: "balance") != nil, !balDay.isEmpty {
                let start: Double = ud.double(forKey: "balance")
                let since: Double = (o["all_since_seconds"] as? Double) ?? 0
                let spent: Double = since / 3600.0 * 0.12
                let left: Double = max(0.0, start - spent)
                let hours: Int = Int(left / 0.12)
                let leftText: String = s.fmtMoney(left)
                s.leftLabel.stringValue = "Ostane približno \(leftText) (okoli \(hours) ur govora)"
                if s.balField.stringValue.isEmpty {
                    let startText: String = String(format: "%.2f", start)
                    s.balField.stringValue = startText.replacingOccurrences(of: ".", with: ",")
                }
            } else {
                s.leftLabel.stringValue = "Vpiši stanje in aplikacija bo odštevala porabo."
            }
        }
    }

    func show() {
        if window == nil {
            build()
            set(state: .idle, message: nil, isError: false)
            checkUpdate(quiet: true)
        }
        refreshInfo()
        NSApp.activate(ignoringOtherApps: true)
        if window?.isVisible != true {
            window?.center()
        }
        window?.makeKeyAndOrderFront(nil)
        if timer == nil {
            timer = Timer.scheduledTimer(withTimeInterval: 2.0, repeats: true) { [weak self] _ in
                self?.refreshInfo()
            }
        }
    }

    /** Racun, bliznjica in stanje dovoljenj. Klice se ob odprtju in vsaki 2 sekundi. */
    func refreshInfo() {
        if window == nil {
            return
        }
        if History.shared.purge() {
            renderHistory()
        }
        account.stringValue = Account.shared.loggedIn ? Account.shared.email : "Nisi prijavljen"
        hint.stringValue = "Bližnjica: " + Cfg.hotLabel + "  (" + Cfg.howLabel + ")"

        let ok = NSColor(srgbRed: 0.45, green: 0.85, blue: 0.55, alpha: 1)
        let bad = NSColor.systemOrange
        let mic = AVCaptureDevice.authorizationStatus(for: .audio)
        if mic == .authorized {
            permMic.stringValue = "✓  Mikrofon je dovoljen"
            permMic.textColor = ok
            permMicBtn.isHidden = true
        } else {
            permMic.stringValue = mic == .notDetermined ? "Mikrofon še ni dovoljen" : "Mikrofon je zavrnjen v nastavitvah"
            permMic.textColor = bad
            permMicBtn.isHidden = false
        }
        if AXIsProcessTrusted() {
            permAx.stringValue = "✓  Samodejni vpis je dovoljen (Dostopnost)"
            permAx.textColor = ok
            permAxBtn.isHidden = true
        } else {
            permAx.stringValue = "Samodejni vpis ni dovoljen (Dostopnost)"
            permAx.textColor = bad
            permAxBtn.isHidden = false
        }
    }

    /** message: besedilo pod gumbom. nil pomeni privzeto za to stanje. */
    func set(state: Dictation.State, message: String?, isError: Bool) {
        if window == nil {
            return
        }
        var color = K.teal
        var text = "Pripravljen. Klikni gumb ali uporabi bližnjico."
        switch state {
        case .listening:
            color = NSColor.systemRed
            text = "Poslušam ..."
        case .finishing:
            color = NSColor.systemOrange
            text = "Zaključujem ..."
        case .idle:
            break
        }
        micBtn.layer?.backgroundColor = color.cgColor
        status.stringValue = message ?? text
        status.textColor = isError ? NSColor.systemRed : NSColor.white
    }

    func setText(_ s: String) {
        if window == nil {
            return
        }
        textView.string = s
        textView.scrollToEndOfDocument(nil)
    }

    @objc private func tapMic() {
        onMic?()
    }

    @objc private func tapSettings() {
        onSettings?()
    }

    @objc private func copyText() {
        let s = textView.string
        if s.isEmpty {
            return
        }
        let pb = NSPasteboard.general
        Clip.own(s)
        status.textColor = NSColor.white
        status.stringValue = "Kopirano v odložišče."
    }

    @objc private func clearText() {
        textView.string = ""
    }

    @objc private func tapPermMic() {
        let st = AVCaptureDevice.authorizationStatus(for: .audio)
        if st == .notDetermined {
            AVCaptureDevice.requestAccess(for: .audio) { _ in
                DispatchQueue.main.async {
                    self.refreshInfo()
                }
            }
        } else if let u = URL(string: "x-apple.systempreferences:com.apple.preference.security?Privacy_Microphone") {
            NSWorkspace.shared.open(u)
        }
    }

    @objc private func tapPermAx() {
        onAskAx?()
        if let u = URL(string: "x-apple.systempreferences:com.apple.preference.security?Privacy_Accessibility") {
            NSWorkspace.shared.open(u)
        }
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
    private let mainWin = MainWindow()
    /** Narek je bil sprozen, ko je bilo v ospredju nase okno: besedilo ostane v oknu, ne vpisuje se drugam. */
    private var inApp = false
    private var hotRef: EventHotKeyRef?
    private var askedAx = false
    private var recording = false
    private var holdStart = Date()
    private var flagGlobal: Any?
    private var flagLocal: Any?
    private var roptDown = false
    private var lastTap = 0.0
    private var axTrusted = false
    private var axTimer: Timer?
    private let clipPicker = ClipPicker()
    private var extraRefs: [EventHotKeyRef] = []
    private var keyGlobal: Any?
    private var leftDownAt = 0.0
    private var lastLeftTap = 0.0

    func applicationDidFinishLaunching(_ notification: Notification) {
        AppDelegate.shared = self
        buildMainMenu()
        setIcon(false)
        menu.delegate = self
        item.menu = menu
        installHotKeyHandler()
        axTrusted = AXIsProcessTrusted()
        applyHotKey()
        // Ko uporabnik dovoli Dostopnost, bliznjico vklopimo na novo, da desna tipka Option zacne delati takoj.
        axTimer = Timer.scheduledTimer(withTimeInterval: 2.0, repeats: true) { [weak self] _ in
            guard let s = self else {
                return
            }
            let now = AXIsProcessTrusted()
            if now != s.axTrusted {
                s.axTrusted = now
                if !s.recording {
                    s.applyHotKey()
                }
            }
        }

        dict.onChange = { [weak self] in
            self?.render()
        }
        dict.onResult = { [weak self] text in
            self?.got(text)
        }
        dict.onFail = { [weak self] msg in
            self?.setIcon(false)
            self?.mainWin.set(state: .idle, message: "Ni šlo: " + msg, isError: true)
            self?.hud.show("Ni šlo", msg, color: NSColor.systemRed, autoHide: 4)
        }
        login.onDone = { [weak self] in
            self?.mainWin.show()
        }
        mainWin.onMic = { [weak self] in
            self?.toggleDict()
        }
        mainWin.onSettings = { [weak self] in
            self?.settings.show()
        }
        clipPicker.onChoose = { [weak self] it in
            self?.pasteItem(it)
        }
        clipPicker.onStay = { [weak self] it, first in
            self?.pasteItem(it, lead: !first)
        }
        Clip.shared.start()
        mainWin.onAskAx = { [weak self] in
            self?.askAccessibility()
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
            mainWin.show()
        } else {
            login.show()
        }
    }

    /** Klik na ikono v Docku spet odpre okno. */
    func applicationShouldHandleReopen(_ sender: NSApplication, hasVisibleWindows flag: Bool) -> Bool {
        if Account.shared.loggedIn {
            mainWin.show()
        } else {
            login.show()
        }
        return true
    }

    /** Zacetek nareka: zapomnimo si, ali je v ospredju nase okno. */
    private func begin() {
        inApp = NSApp.isActive
        // trak gre na zaslon, kjer je okno, v katerega pises
        hud.pinned = Hud.targetScreen()
        dict.start()
    }

    private func toggleDict() {
        if dict.state == .idle {
            begin()
        } else {
            dict.toggle()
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
        mainWin.set(state: dict.state, message: nil, isError: false)
        if dict.state != .idle {
            mainWin.setText(dict.liveText)
        }
        switch dict.state {
        case .listening:
            setIcon(true)
            hud.show("Poslušam", dict.liveText, color: NSColor.systemRed, autoHide: 0, finalCount: dict.finalCount, pulse: true)
        case .finishing:
            setIcon(true)
            hud.show("Zaključujem", dict.liveText, color: K.teal, autoHide: 0, finalCount: dict.finalCount)
        case .idle:
            setIcon(false)
        }
    }

    private func got(_ text: String) {
        if text.isEmpty {
            mainWin.set(state: .idle, message: "Nič nisem slišal. Poskusi še enkrat.", isError: true)
            hud.show("Nič nisem slišal", "Poskusi še enkrat.", color: NSColor.systemOrange, autoHide: 2.5)
            return
        }
        let st = Cfg.style
        if st == "none" {
            finish(text)
            return
        }
        mainWin.set(state: .idle, message: "Urejam ...", isError: false)
        mainWin.setBusy(true)
        hud.show("Urejam", tail(text), color: K.teal, autoHide: 0, spin: true)
        Account.shared.restyle(text, style: st) { out in
            self.finish(out ?? text)
        }
    }

    /** Koncno besedilo: v nasem oknu ostane tam in gre v odlozisce, drugje se vpise na kurzor. */
    private func finish(_ text: String) {
        mainWin.setBusy(false)
        History.shared.add(text)
        Clip.shared.addText(text, kind: "narek", src: "narek")
        mainWin.setText(text)
        if inApp {
            let pb = NSPasteboard.general
            Clip.own(text)
            hud.hide()
            mainWin.set(state: .idle, message: "Končano. Besedilo je tudi v odložišču (⌘V).", isError: false)
            return
        }
        mainWin.set(state: .idle, message: "Končano.", isError: false)
        paste(text)
    }

    /** Besedilo gre v odlozisce in se s Cmd+V vpise tja, kjer je kurzor. Staro odlozisce se vrne. */
    private func paste(_ text: String) {
        let pb = NSPasteboard.general
        let old = pb.string(forType: .string)
        Clip.own(text)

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
                    Clip.own(o)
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
                    begin()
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
            toggleDict()
        }
    }

    /** Vse bliznjice pridejo sem. 1: narek, 2: hitri izbor, 11 do 13: vpis enega od zadnjih treh. */
    func hotKey(_ id: Int, _ down: Bool) {
        if id == 1 {
            hotEvent(down)
            return
        }
        if !down || recording {
            return
        }
        if id == 2 {
            togglePicker()
        } else if id >= 11 && id <= 13 {
            let items = Clip.shared.items
            let i = id - 11
            if i < items.count {
                let it = items[i]
                // kratek zamik, da spustis tipki bliznjice
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.25) {
                    self.pasteItem(it)
                }
            }
        }
    }

    private func togglePicker() {
        if clipPicker.isOpen {
            clipPicker.close()
        } else {
            clipPicker.open()
        }
    }

    /** Vnos iz zgodovine gre na odlozisce in se s Cmd+V vpise tja, kjer je kurzor. */
    private func pasteItem(_ it: Clip.Item, lead: Bool = false) {
        if !Clip.shared.put(it) {
            hud.show("Tega ni več", "Datoteka ali slika je bila medtem izbrisana.", color: NSColor.systemOrange, autoHide: 3)
            return
        }
        // vec vnosov zapored: besedilo dobi spredaj novo vrstico, da se ne zlepi s prejsnjim
        if lead && it.kind != "image" && it.kind != "files" {
            let lf = String(UnicodeScalar(10))
            Clip.own(lf + it.text)
        }
        if !AXIsProcessTrusted() {
            hud.show("V odložišču", "Pritisni ⌘V. Za samodejni vpis dovoli Dostopnost.", color: K.teal, autoHide: 5)
            return
        }
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.12) {
            self.postPaste()
        }
    }

    private func postPaste() {
        let src = CGEventSource(stateID: .combinedSessionState)
        let down = CGEvent(keyboardEventSource: src, virtualKey: CGKeyCode(kVK_ANSI_V), keyDown: true)
        let up = CGEvent(keyboardEventSource: src, virtualKey: CGKeyCode(kVK_ANSI_V), keyDown: false)
        down?.flags = .maskCommand
        up?.flags = .maskCommand
        down?.post(tap: .cghidEventTap)
        up?.post(tap: .cghidEventTap)
    }

    private func installHotKeyHandler() {
        var specs = [
            EventTypeSpec(eventClass: OSType(kEventClassKeyboard), eventKind: UInt32(kEventHotKeyPressed)),
            EventTypeSpec(eventClass: OSType(kEventClassKeyboard), eventKind: UInt32(kEventHotKeyReleased))
        ]
        InstallEventHandler(GetApplicationEventTarget(), { _, ev, _ -> OSStatus in
            var hk = EventHotKeyID()
            let st = GetEventParameter(ev, EventParamName(kEventParamDirectObject), EventParamType(typeEventHotKeyID), nil, MemoryLayout<EventHotKeyID>.size, nil, &hk)
            if st != noErr {
                return st
            }
            let down = GetEventKind(ev) == UInt32(kEventHotKeyPressed)
            let id = Int(hk.id)
            DispatchQueue.main.async {
                AppDelegate.shared?.hotKey(id, down)
            }
            return noErr
        }, 2, &specs, nil, nil)
    }

    private func unregisterHotKey() {
        if let r = hotRef {
            UnregisterEventHotKey(r)
            hotRef = nil
        }
        for r in extraRefs {
            UnregisterEventHotKey(r)
        }
        extraRefs = []
        if let m = flagGlobal {
            NSEvent.removeMonitor(m)
            flagGlobal = nil
        }
        if let m = flagLocal {
            NSEvent.removeMonitor(m)
            flagLocal = nil
        }
        if let m = keyGlobal {
            NSEvent.removeMonitor(m)
            keyGlobal = nil
        }
        roptDown = false
        lastLeftTap = 0
        leftDownAt = 0
    }

    private func registerExtra(_ code: Int, _ mods: Int, _ id: UInt32) {
        let hid = EventHotKeyID(signature: OSType(0x46514454), id: id)
        var ref: EventHotKeyRef?
        let st = RegisterEventHotKey(UInt32(code), UInt32(mods), hid, GetApplicationEventTarget(), 0, &ref)
        if st == noErr, let r = ref {
            extraRefs.append(r)
        }
    }

    /** Vklopi bliznjice po trenutnih nastavitvah. */
    private func applyHotKey() {
        unregisterHotKey()

        // odlozisce: hitri izbor in neposreden vpis zadnjih treh
        let ca = controlKey | optionKey
        registerExtra(kVK_ANSI_V, ca, 2)
        registerExtra(kVK_ANSI_1, ca, 11)
        registerExtra(kVK_ANSI_2, ca, 12)
        registerExtra(kVK_ANSI_3, ca, 13)

        let needFlags = Cfg.hkType != "combo" || Cfg.clipLeft
        if needFlags {
            if !AXIsProcessTrusted() && Cfg.hkType != "combo" {
                askAccessibility()
            }
            flagGlobal = NSEvent.addGlobalMonitorForEvents(matching: .flagsChanged) { [weak self] e in
                self?.flags(e)
            }
            flagLocal = NSEvent.addLocalMonitorForEvents(matching: .flagsChanged) { [weak self] e in
                self?.flags(e)
                return e
            }
            // katerakoli druga tipka med pritiskoma pomeni, da to ni dvojni pritisk
            keyGlobal = NSEvent.addGlobalMonitorForEvents(matching: .keyDown) { [weak self] _ in
                self?.lastLeftTap = 0
                self?.leftDownAt = 0
            }
        }
        if Cfg.hkType != "combo" {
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

    /** Leva tipka Option: dva kratka pritiska zapored odpreta hitri izbor iz odlozisca. */
    private func leftOption(_ e: NSEvent) {
        if !Cfg.clipLeft || recording {
            return
        }
        let now = Date().timeIntervalSince1970
        let down = e.modifierFlags.contains(.option)
        if down {
            leftDownAt = now
            return
        }
        let held: Double = now - leftDownAt
        if leftDownAt <= 0 || held > 0.3 {
            lastLeftTap = 0
            return
        }
        leftDownAt = 0
        let gap: Double = now - lastLeftTap
        if gap < 0.45 {
            lastLeftTap = 0
            togglePicker()
        } else {
            lastLeftTap = now
        }
    }

    /** Tipki Option: sistem javi samo spremembo, zato stanje vodimo sami. */
    private func flags(_ e: NSEvent) {
        let code = Int(e.keyCode)
        if code == kVK_Option {
            leftOption(e)
            return
        }
        if code != kVK_RightOption || Cfg.hkType == "combo" {
            return
        }
        let down = e.modifierFlags.contains(.option) && !roptDown
        if down == roptDown {
            return
        }
        roptDown = down
        if Cfg.hkType == "ropt2" {
            // dvakrat hitro za zacetek, en pritisk za konec
            if !down || recording {
                return
            }
            if dict.state == .listening {
                lastTap = 0
                dict.stop()
                return
            }
            let now = Date().timeIntervalSince1970
            if now - lastTap < 0.45 {
                lastTap = 0
                if dict.state == .idle {
                    begin()
                }
            } else {
                lastTap = now
            }
            return
        }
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
        let clips = Array(Clip.shared.items.prefix(9))
        if !clips.isEmpty {
            add(m, "Odložišče in nareki", nil)
            for (i, it) in clips.enumerated() {
                let mi = NSMenuItem(title: Clip.line(it, 46), action: #selector(menuClip(_:)), keyEquivalent: String(i + 1))
                mi.target = self
                mi.tag = i
                mi.image = NSImage(systemSymbolName: Clip.symbol(it), accessibilityDescription: nil)
                m.addItem(mi)
            }
            m.addItem(NSMenuItem.separator())
        }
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

        add(m, "Odpri odložišče    ⌃⌥V", #selector(menuPicker))
        add(m, "Počisti odložišče", #selector(menuClearClips))
        add(m, "Odpri okno", #selector(menuOpen))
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
            self.toggleDict()
        }
    }

    @objc private func pickStyle(_ sender: NSMenuItem) {
        if let s = sender.representedObject as? String {
            Cfg.style = s
        }
    }

    @objc private func menuClip(_ sender: NSMenuItem) {
        let items = Clip.shared.items
        let i = sender.tag
        if i < 0 || i >= items.count {
            return
        }
        let it = items[i]
        // meni se mora najprej zapreti, da fokus ostane v aplikaciji, kamor pises
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.2) {
            self.pasteItem(it)
        }
    }

    @objc private func menuPicker() {
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.15) {
            self.clipPicker.open()
        }
    }

    @objc private func menuClearClips() {
        Clip.shared.clear()
    }

    @objc private func menuOpen() {
        mainWin.show()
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
        mainWin.refreshInfo()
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
app.setActivationPolicy(Cfg.dock ? .regular : .accessory)
app.run()
