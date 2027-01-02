// SPDX-License-Identifier: GPL-3.0-only
import Combine
import Foundation

/// Custom terminal dock shortcuts, mirroring the Android `TerminalCustomShortcut` model:
/// quick-input text snippets and modifier combinations over core key codes
/// (TL_INPUT_KEY_*: Enter 2, Backspace 3, Tab 4, Esc 5, Del 6, Home 8, End 9, PageUp 10,
/// PageDown 11, arrows 12–15, F1–F12 16–27; character keys use key 1 with a scalar).
enum TerminalShortcutKind: String, Codable { case combination, quickInput, stickyModifier }

struct TerminalCustomShortcut: Codable, Identifiable, Equatable {
    static let maxShortcuts = 24
    static let maxQuickInput = 4096
    var id: String
    var label: String
    var kind: TerminalShortcutKind
    var text: String
    var key: UInt32
    var scalar: UInt32
    var shift: Bool
    var alt: Bool
    var control: Bool
    var modifiers: UInt32 { (shift ? 1 : 0) | (alt ? 2 : 0) | (control ? 4 : 0) }
    var canonical: String {
        var parts: [String] = []
        if control { parts.append("Ctrl") }; if alt { parts.append("Alt") }; if shift { parts.append("Shift") }
        if kind == .stickyModifier {
            return parts.joined(separator: "+")
        }
        if key == 1, let scalar = Unicode.Scalar(scalar) {
            if scalar.value == 32 {
                parts.append("Space")
            } else if (control || alt), scalar.value >= 97 && scalar.value <= 122,
                      let upper = Unicode.Scalar(scalar.value - 32) {
                parts.append(String(Character(upper)))
            } else {
                parts.append(String(Character(scalar)))
            }
        }
        else if let named = TerminalCustomShortcut.specialKeys.first(where: { $0.1 == key }) { parts.append(named.0) }
        else { parts.append("Key \(key)") }
        return parts.joined(separator: "+")
    }
    var displayLabel: String { label.isEmpty ? canonical : label }
    /// Stable key for duplicate/preset matching across combinations and sticky modifiers.
    var combinationLookupKey: String? {
        guard let value = normalized else { return nil }
        switch value.kind {
        case .combination:
            return "\(value.key):\(value.scalar):\(value.modifiers)"
        case .stickyModifier:
            return "sticky:\(value.modifiers)"
        case .quickInput:
            return nil
        }
    }
    /// Mirrors Android normalization: bounded id charset, capped label, canonical combination value.
    var normalized: TerminalCustomShortcut? {
        let trimmedID = id.trimmingCharacters(in: .whitespaces)
        guard trimmedID.count <= 64, !trimmedID.isEmpty,
              trimmedID.allSatisfy({ $0.isLetter || $0.isNumber || $0 == "-" || $0 == "_" }) else { return nil }
        let trimmedLabel = String(label.trimmingCharacters(in: .whitespaces).prefix(16))
        var value = self
        value.id = trimmedID; value.label = trimmedLabel
        switch kind {
        case .quickInput:
            let taken = String(text.prefix(Self.maxQuickInput))
            guard !taken.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return nil }
            value.text = taken
        case .combination:
            guard Self.valid(key: key, scalar: scalar, shift: shift, alt: alt, control: control) else { return nil }
            if key == 1 {
                if !control && !alt && shift {
                    value.scalar = Self.shiftedCodePoint(scalar)
                    value.shift = false
                } else if (control || alt), value.scalar >= 65 && value.scalar <= 90 {
                    // Normalize ASCII uppercase letter to lowercase base scalar while preserving Shift.
                    value.scalar += 32
                }
            }
        case .stickyModifier:
            guard control || alt || shift else { return nil }
            value.text = ""
            value.key = 0
            value.scalar = 0
        }
        return value
    }
    static func valid(key: UInt32, scalar: UInt32, shift: Bool, alt: Bool, control: Bool) -> Bool {
        if key == 1 {
            guard let unicode = Unicode.Scalar(scalar), !CharacterSet.controlCharacters.contains(unicode) else { return false }
            // Android accepts printable character shortcuts, including the canonical
            // scalar left after Shift-only input has been folded during normalization.
            return true
        }
        return specialKeys.contains { $0.1 == key }
    }
    /// Port of Android `terminalShiftedCodePoint` for canonical combination storage.
    static func shiftedCodePoint(_ scalar: UInt32) -> UInt32 {
        let pairs: [String: String] = ["1": "!", "2": "@", "3": "#", "4": "$", "5": "%", "6": "^", "7": "&", "8": "*",
            "9": "(", "0": ")", "-": "_", "=": "+", "[": "{", "]": "}", "\\": "|", ";": ":", "'": "\"",
            ",": "<", ".": ">", "/": "?", "`": "~"]
        guard let character = Unicode.Scalar(scalar).map(Character.init), character.unicodeScalars.count == 1 else { return scalar }
        if let shifted = pairs[String(character)] { return String(shifted).unicodeScalars.first!.value }
        return String(character).uppercased().unicodeScalars.first?.value ?? scalar
    }
    static let specialKeys: [(String, UInt32)] = [
        ("Esc", 5), ("Tab", 4), ("Enter", 2), ("⌫", 3), ("Del", 6), ("Ins", 7), ("Home", 8), ("End", 9),
        ("PageUp", 10), ("PageDown", 11), ("↑", 12), ("↓", 13), ("←", 14), ("→", 15),
        ("F1", 16), ("F2", 17), ("F3", 18), ("F4", 19), ("F5", 20), ("F6", 21),
        ("F7", 22), ("F8", 23), ("F9", 24), ("F10", 25), ("F11", 26), ("F12", 27),
    ]
    static let defaultPresets: [TerminalCustomShortcut] = [
        TerminalCustomShortcut(id: "preset-sticky-shift", label: "Shift", kind: .stickyModifier, text: "", key: 0, scalar: 0, shift: true, alt: false, control: false),
        TerminalCustomShortcut(id: "preset-ctrl-a", label: "Ctrl+A", kind: .combination, text: "", key: 1, scalar: 97, shift: false, alt: false, control: true),
        TerminalCustomShortcut(id: "preset-ctrl-e", label: "Ctrl+E", kind: .combination, text: "", key: 1, scalar: 101, shift: false, alt: false, control: true),
        TerminalCustomShortcut(id: "preset-ctrl-d", label: "Ctrl+D", kind: .combination, text: "", key: 1, scalar: 100, shift: false, alt: false, control: true),
        TerminalCustomShortcut(id: "preset-ctrl-l", label: "Ctrl+L", kind: .combination, text: "", key: 1, scalar: 108, shift: false, alt: false, control: true),
        TerminalCustomShortcut(id: "preset-ctrl-r", label: "Ctrl+R", kind: .combination, text: "", key: 1, scalar: 114, shift: false, alt: false, control: true),
        TerminalCustomShortcut(id: "preset-ctrl-w", label: "Ctrl+W", kind: .combination, text: "", key: 1, scalar: 119, shift: false, alt: false, control: true),
        TerminalCustomShortcut(id: "preset-ctrl-u", label: "Ctrl+U", kind: .combination, text: "", key: 1, scalar: 117, shift: false, alt: false, control: true),
        TerminalCustomShortcut(id: "preset-ctrl-z", label: "Ctrl+Z", kind: .combination, text: "", key: 1, scalar: 122, shift: false, alt: false, control: true),
        TerminalCustomShortcut(id: "preset-shift-tab", label: "Shift+Tab", kind: .combination, text: "", key: 4, scalar: 0, shift: true, alt: false, control: false),
        TerminalCustomShortcut(id: "preset-shift-enter", label: "Shift+↵", kind: .combination, text: "", key: 2, scalar: 0, shift: true, alt: false, control: false),
        TerminalCustomShortcut(id: "preset-ctrl-left", label: "Ctrl+←", kind: .combination, text: "", key: 14, scalar: 0, shift: false, alt: false, control: true),
        TerminalCustomShortcut(id: "preset-ctrl-right", label: "Ctrl+→", kind: .combination, text: "", key: 15, scalar: 0, shift: false, alt: false, control: true),
        TerminalCustomShortcut(id: "preset-ctrl-b", label: "Ctrl+B", kind: .combination, text: "", key: 1, scalar: 98, shift: false, alt: false, control: true),
        TerminalCustomShortcut(id: "preset-ctrl-shift-c", label: "Ctrl+Shift+C", kind: .combination, text: "", key: 1, scalar: 99, shift: true, alt: false, control: true),
        TerminalCustomShortcut(id: "preset-ctrl-shift-v", label: "Ctrl+Shift+V", kind: .combination, text: "", key: 1, scalar: 118, shift: true, alt: false, control: true),
        TerminalCustomShortcut(id: "preset-alt-b", label: "Alt+B", kind: .combination, text: "", key: 1, scalar: 98, shift: false, alt: true, control: false),
        TerminalCustomShortcut(id: "preset-alt-f", label: "Alt+F", kind: .combination, text: "", key: 1, scalar: 102, shift: false, alt: true, control: false),
        TerminalCustomShortcut(id: "preset-home", label: "Home", kind: .combination, text: "", key: 8, scalar: 0, shift: false, alt: false, control: false),
        TerminalCustomShortcut(id: "preset-end", label: "End", kind: .combination, text: "", key: 9, scalar: 0, shift: false, alt: false, control: false),
        TerminalCustomShortcut(id: "preset-pgup", label: "PgUp", kind: .combination, text: "", key: 10, scalar: 0, shift: false, alt: false, control: false),
        TerminalCustomShortcut(id: "preset-pgdn", label: "PgDn", kind: .combination, text: "", key: 11, scalar: 0, shift: false, alt: false, control: false),
    ]
}

enum StickyModifierState: Equatable {
    case off
    case armed
    case locked
}

/// Three-state sticky modifier model mirroring Android:
/// - Tap: off -> armed (one-shot), quick double-tap (<= 400ms) -> locked, pause + tap -> off.
/// - Long-press: -> locked (or off if already locked).
/// - consumeOneShot() clears armed modifiers while preserving locked modifiers.
struct StickyTerminalModifiers: Equatable {
    static let doubleTapWindow: TimeInterval = 0.4
    var control: StickyModifierState = .off
    var alt: StickyModifierState = .off
    var shift: StickyModifierState = .off
    private var controlArmedAt: TimeInterval = 0
    private var altArmedAt: TimeInterval = 0
    private var shiftArmedAt: TimeInterval = 0

    var isControlActive: Bool { control != .off }
    var isAltActive: Bool { alt != .off }
    var isShiftActive: Bool { shift != .off }
    var isActive: Bool { isControlActive || isAltActive || isShiftActive }
    var modifierMask: UInt32 { (isShiftActive ? 1 : 0) | (isAltActive ? 2 : 0) | (isControlActive ? 4 : 0) }

    mutating func tapControl(at now: TimeInterval = ProcessInfo.processInfo.systemUptime) {
        switch control {
        case .off:
            control = .armed
            controlArmedAt = now
        case .armed:
            let elapsed = now - controlArmedAt
            if elapsed >= 0 && elapsed <= Self.doubleTapWindow {
                control = .locked
            } else {
                control = .off
                controlArmedAt = 0
            }
        case .locked:
            control = .off
            controlArmedAt = 0
        }
    }

    mutating func longPressControl() {
        if control == .locked {
            control = .off
            controlArmedAt = 0
        } else {
            control = .locked
        }
    }

    mutating func tapAlt(at now: TimeInterval = ProcessInfo.processInfo.systemUptime) {
        switch alt {
        case .off:
            alt = .armed
            altArmedAt = now
        case .armed:
            let elapsed = now - altArmedAt
            if elapsed >= 0 && elapsed <= Self.doubleTapWindow {
                alt = .locked
            } else {
                alt = .off
                altArmedAt = 0
            }
        case .locked:
            alt = .off
            altArmedAt = 0
        }
    }

    mutating func longPressAlt() {
        if alt == .locked {
            alt = .off
            altArmedAt = 0
        } else {
            alt = .locked
        }
    }

    mutating func tapShift(at now: TimeInterval = ProcessInfo.processInfo.systemUptime) {
        switch shift {
        case .off:
            shift = .armed
            shiftArmedAt = now
        case .armed:
            let elapsed = now - shiftArmedAt
            if elapsed >= 0 && elapsed <= Self.doubleTapWindow {
                shift = .locked
            } else {
                shift = .off
                shiftArmedAt = 0
            }
        case .locked:
            shift = .off
            shiftArmedAt = 0
        }
    }

    mutating func longPressShift() {
        if shift == .locked {
            shift = .off
            shiftArmedAt = 0
        } else {
            shift = .locked
        }
    }

    func state(control useControl: Bool, alt useAlt: Bool, shift useShift: Bool) -> StickyModifierState {
        var states: [StickyModifierState] = []
        if useControl { states.append(control) }
        if useAlt { states.append(alt) }
        if useShift { states.append(shift) }
        guard !states.isEmpty else { return .off }
        if states.allSatisfy({ $0 == .locked }) { return .locked }
        if states.allSatisfy({ $0 != .off }) { return .armed }
        return .off
    }

    mutating func tap(control useControl: Bool, alt useAlt: Bool, shift useShift: Bool, at now: TimeInterval = ProcessInfo.processInfo.systemUptime) {
        guard useControl || useAlt || useShift else { return }
        if useControl && !useAlt && !useShift { tapControl(at: now); return }
        if !useControl && useAlt && !useShift { tapAlt(at: now); return }
        if !useControl && !useAlt && useShift { tapShift(at: now); return }
        switch state(control: useControl, alt: useAlt, shift: useShift) {
        case .off:
            if useControl && control == .off { control = .armed; controlArmedAt = now }
            if useAlt && alt == .off { alt = .armed; altArmedAt = now }
            if useShift && shift == .off { shift = .armed; shiftArmedAt = now }
        case .armed:
            var armedTimes: [TimeInterval] = []
            if useControl && control == .armed { armedTimes.append(controlArmedAt) }
            if useAlt && alt == .armed { armedTimes.append(altArmedAt) }
            if useShift && shift == .armed { armedTimes.append(shiftArmedAt) }
            let latest = armedTimes.max() ?? 0
            let elapsed = now - latest
            if latest > 0 && elapsed >= 0 && elapsed <= Self.doubleTapWindow {
                if useControl { control = .locked }
                if useAlt { alt = .locked }
                if useShift { shift = .locked }
            } else {
                if useControl { control = .off; controlArmedAt = 0 }
                if useAlt { alt = .off; altArmedAt = 0 }
                if useShift { shift = .off; shiftArmedAt = 0 }
            }
        case .locked:
            if useControl { control = .off; controlArmedAt = 0 }
            if useAlt { alt = .off; altArmedAt = 0 }
            if useShift { shift = .off; shiftArmedAt = 0 }
        }
    }

    mutating func longPress(control useControl: Bool, alt useAlt: Bool, shift useShift: Bool) {
        guard useControl || useAlt || useShift else { return }
        if useControl && !useAlt && !useShift { longPressControl(); return }
        if !useControl && useAlt && !useShift { longPressAlt(); return }
        if !useControl && !useAlt && useShift { longPressShift(); return }
        let unlock = state(control: useControl, alt: useAlt, shift: useShift) == .locked
        if useControl { control = unlock ? .off : .locked; if unlock { controlArmedAt = 0 } }
        if useAlt { alt = unlock ? .off : .locked; if unlock { altArmedAt = 0 } }
        if useShift { shift = unlock ? .off : .locked; if unlock { shiftArmedAt = 0 } }
    }

    mutating func consumeOneShot() {
        if control == .armed { control = .off; controlArmedAt = 0 }
        if alt == .armed { alt = .off; altArmedAt = 0 }
        if shift == .armed { shift = .off; shiftArmedAt = 0 }
    }

    mutating func clearAll() {
        control = .off; controlArmedAt = 0
        alt = .off; altArmedAt = 0
        shift = .off; shiftArmedAt = 0
    }
}

enum TerminalShortcutLayout {
    /// Balanced two-row distribution for customs, mirroring Android's shortest-row balancing.
    static func balancedRows(_ customs: [TerminalCustomShortcut]) -> (top: [TerminalCustomShortcut], bottom: [TerminalCustomShortcut]) {
        var top: [TerminalCustomShortcut] = [], bottom: [TerminalCustomShortcut] = []
        for shortcut in customs { if top.count <= bottom.count { top.append(shortcut) } else { bottom.append(shortcut) } }
        return (top, bottom)
    }
}

/// Device-local dock preferences (UserDefaults, like Android SharedPreferences: UI comfort, not secrets).
@MainActor final class TerminalShortcutStore: ObservableObject {
    struct Removal {
        let entries: [(index: Int, shortcut: TerminalCustomShortcut)]
    }

    private let defaults: UserDefaults
    @Published var twoRows: Bool {
        didSet { defaults.set(twoRows, forKey: "terminal-shortcuts-two-rows") }
    }
    @Published private(set) var customs: [TerminalCustomShortcut] {
        didSet { defaults.set((try? JSONEncoder().encode(customs)) ?? Data(), forKey: "terminal-shortcuts-custom") }
    }
    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
        twoRows = defaults.object(forKey: "terminal-shortcuts-two-rows") as? Bool ?? true
        customs = Self.load(defaults.data(forKey: "terminal-shortcuts-custom"))
        // Save the repaired list as well, so duplicates and invalid entries do not return.
        defaults.set(try? JSONEncoder().encode(customs), forKey: "terminal-shortcuts-custom")
    }
    func upsert(_ shortcut: TerminalCustomShortcut) throws {
        guard let value = shortcut.normalized else { throw ClientError.unavailable("快捷键配置无效，请检查名称与内容。") }
        if let index = customs.firstIndex(where: { $0.id == value.id }) {
            customs[index] = value
        } else {
            guard customs.count < TerminalCustomShortcut.maxShortcuts else { throw ClientError.limitExceeded }
            customs.append(value)
        }
    }
    func remove(_ id: String) { customs.removeAll { $0.id == id } }

    func move(from offsets: IndexSet, to destination: Int) {
        guard !offsets.isEmpty, (0...customs.count).contains(destination),
              offsets.allSatisfy({ customs.indices.contains($0) }) else { return }
        let moving = offsets.sorted().map { customs[$0] }
        var remaining = customs.enumerated().filter { !offsets.contains($0.offset) }.map(\.element)
        let insertion = destination - offsets.filter { $0 < destination }.count
        remaining.insert(contentsOf: moving, at: insertion)
        customs = remaining
    }

    func remove(at offsets: IndexSet) -> Removal? {
        let entries = offsets.sorted().compactMap { index -> (index: Int, shortcut: TerminalCustomShortcut)? in
            customs.indices.contains(index) ? (index, customs[index]) : nil
        }
        guard !entries.isEmpty else { return nil }
        customs = customs.enumerated().filter { !offsets.contains($0.offset) }.map(\.element)
        return Removal(entries: entries)
    }

    func restore(_ removal: Removal) throws {
        let currentIDs = Set(customs.map(\.id))
        let missing = removal.entries.filter { !currentIDs.contains($0.shortcut.id) }
        guard customs.count + missing.count <= TerminalCustomShortcut.maxShortcuts else { throw ClientError.limitExceeded }
        var next = customs
        for entry in missing.sorted(by: { $0.index < $1.index }) {
            next.insert(entry.shortcut, at: min(entry.index, next.count))
        }
        customs = next
    }

    private static func load(_ data: Data?) -> [TerminalCustomShortcut] {
        guard let data, data.count <= 1_048_576,
              let items = try? JSONSerialization.jsonObject(with: data) as? [Any] else { return [] }
        var result: [TerminalCustomShortcut] = [], admitted = Set<String>()
        for item in items {
            guard let raw = try? JSONSerialization.data(withJSONObject: item, options: .fragmentsAllowed),
                  let shortcut = try? JSONDecoder().decode(TerminalCustomShortcut.self, from: raw),
                  let value = shortcut.normalized, admitted.insert(value.id).inserted else { continue }
            result.append(value)
            if result.count == TerminalCustomShortcut.maxShortcuts { break }
        }
        return result
    }
}
