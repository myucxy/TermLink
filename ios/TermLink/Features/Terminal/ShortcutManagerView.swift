// SPDX-License-Identifier: GPL-3.0-only
import SwiftUI

struct ShortcutManagerView: View {
    @EnvironmentObject var shortcuts: TerminalShortcutStore
    @State private var editing: TerminalCustomShortcut?
    @State private var removed: TerminalShortcutStore.Removal?
    @State private var failure: String?
    var body: some View {
        Form {
            Section {
                Picker("Dock 布局", selection: $shortcuts.twoRows) {
                    Text("单行").tag(false); Text("两行").tag(true)
                }.pickerStyle(.segmented)
            } footer: { Text("点击编辑可拖动排序；自定义快捷键按顺序自动分配到 Dock 行，最多 \(TerminalCustomShortcut.maxShortcuts) 个。") }
            Section("常用预设（一键添加）") {
                let existingKeys = Set(shortcuts.customs.compactMap(\.combinationLookupKey))
                let canAdd = shortcuts.customs.count < TerminalCustomShortcut.maxShortcuts
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(TerminalCustomShortcut.defaultPresets) { preset in
                            let added = preset.combinationLookupKey.map(existingKeys.contains) ?? false
                            let chipTitle = preset.kind == .stickyModifier ? "\(preset.displayLabel)（粘滞）" : preset.displayLabel
                            Button {
                                var item = preset
                                item.id = "\(preset.id)-\(UUID().uuidString.prefix(8).lowercased())"
                                do { try shortcuts.upsert(item) } catch { failure = error.localizedDescription }
                            } label: {
                                Label(chipTitle, systemImage: added ? "checkmark" : "plus")
                                    .font(.caption.monospaced())
                                    .padding(.horizontal, 10)
                                    .padding(.vertical, 6)
                                    .background(added ? Color.accentColor.opacity(0.18) : Color.secondary.opacity(0.14), in: Capsule())
                            }
                            .buttonStyle(.plain)
                            .disabled(added || !canAdd)
                        }
                    }
                    .padding(.vertical, 2)
                }
            }
            Section {
                ForEach(shortcuts.customs) { shortcut in
                    Button { editing = shortcut } label: {
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(shortcut.displayLabel).foregroundStyle(.primary)
                                Text(shortcut.kind == .quickInput
                                     ? String(shortcut.text.prefix(60))
                                     : (shortcut.kind == .stickyModifier ? "粘滞修饰键 · \(shortcut.canonical)" : shortcut.canonical))
                                    .font(.caption).foregroundStyle(.secondary).lineLimit(1)
                            }
                            Spacer()
                            Image(systemName: "chevron.right").font(.caption).foregroundStyle(.tertiary)
                        }
                    }
                }.onMove { offsets, destination in shortcuts.move(from: offsets, to: destination) }
                    .onDelete { removed = shortcuts.remove(at: $0) }
                Button { editing = TerminalCustomShortcut(id: UUID().uuidString.lowercased(), label: "", kind: .combination,
                    text: "", key: 1, scalar: 0, shift: false, alt: false, control: true) } label: { Label("添加快捷键", systemImage: "plus") }
            } header: { Text("自定义快捷键") }
        }
        .navigationTitle("快捷键")
        .toolbar { EditButton() }
        .sheet(item: $editing) { shortcut in
            NavigationStack { ShortcutEditorView(original: shortcut) }
        }
        .confirmationDialog("已删除快捷键", isPresented: Binding(
            get: { removed != nil }, set: { if !$0 { removed = nil } })) {
            Button("撤销删除") {
                guard let value = removed else { return }
                do { try shortcuts.restore(value) } catch { failure = error.localizedDescription }
                removed = nil
            }
            Button("关闭", role: .cancel) { removed = nil }
        } message: { Text("可一次恢复刚删除的快捷键及其顺序。") }
        .alert("无法恢复快捷键", isPresented: Binding(
            get: { failure != nil }, set: { if !$0 { failure = nil } })) {
            Button("好", role: .cancel) { failure = nil }
        } message: { Text(failure ?? "") }
    }
}

struct ShortcutEditorView: View {
    private enum KeyCategory: String, CaseIterable, Identifiable {
        case letters = "字母"
        case symbols = "数字/符号"
        case special = "特殊键"
        var id: String { rawValue }
    }
    private static let letterKeys: [String] = (65...90).compactMap { Unicode.Scalar($0).map { String(Character($0)) } }
    private static let symbolKeys: [(String, String)] = (0...9).map { ("\($0)", "\($0)") } + [
        ("-", "-"), ("=", "="), ("[", "["), ("]", "]"), ("\\", "\\"), (";", ";"),
        ("'", "'"), (",", ","), (".", "."), ("/", "/"), ("`", "`"), ("+", "+"), ("Space", " "),
    ]

    let original: TerminalCustomShortcut
    @EnvironmentObject var shortcuts: TerminalShortcutStore
    @Environment(\.dismiss) private var dismiss
    @State private var kind: TerminalShortcutKind
    @State private var label = ""
    @State private var text = ""
    @State private var baseKey: UInt32 = 1
    @State private var character = ""
    @State private var shift = false
    @State private var alt = false
    @State private var control = false
    @State private var isStickyModifier = false
    @State private var category: KeyCategory = .letters
    init(original: TerminalCustomShortcut) {
        self.original = original
        _kind = State(initialValue: original.kind == .quickInput ? .quickInput : .combination)
        _isStickyModifier = State(initialValue: original.kind == .stickyModifier)
        _label = State(initialValue: original.label)
        _text = State(initialValue: original.text); _baseKey = State(initialValue: original.key == 0 ? 1 : original.key)
        _shift = State(initialValue: original.shift); _alt = State(initialValue: original.alt); _control = State(initialValue: original.control)
        if original.kind == .combination, original.key == 1, let scalar = Unicode.Scalar(original.scalar) {
            let char = String(Character(scalar))
            _character = State(initialValue: char)
            _category = State(initialValue: char.first?.isLetter == true ? .letters : .symbols)
        } else if original.kind == .combination, original.key != 1 {
            _category = State(initialValue: .special)
        }
    }
    private var effectiveKind: TerminalShortcutKind {
        kind == .combination && isStickyModifier ? .stickyModifier : kind
    }
    private var previewCombination: TerminalCustomShortcut? {
        guard effectiveKind == .combination || effectiveKind == .stickyModifier else { return nil }
        var value = original
        value.kind = effectiveKind; value.shift = shift; value.alt = alt; value.control = control
        if effectiveKind == .stickyModifier {
            value.key = 0; value.scalar = 0
        } else {
            value.key = baseKey
            value.scalar = baseKey == 1 ? (character.unicodeScalars.count == 1 ? character.unicodeScalars.first!.value : 0) : 0
        }
        return value.normalized
    }
    private var isEditingExisting: Bool {
        shortcuts.customs.contains { $0.id == original.id }
    }
    private var isDuplicateCombination: Bool {
        guard let key = previewCombination?.combinationLookupKey else { return false }
        let builtInCtrlC = "1:99:4"
        if key == builtInCtrlC { return true }
        return shortcuts.customs.contains { $0.id != original.id && $0.combinationLookupKey == key }
    }
    var body: some View {
        Form {
            Picker("类型", selection: $kind) { Text("组合键").tag(TerminalShortcutKind.combination); Text("快捷输入").tag(TerminalShortcutKind.quickInput) }
            TextField("显示名称（留空自动生成）", text: $label)
            if kind == .quickInput {
                TextEditor(text: $text).frame(minHeight: 100)
                    .accessibilityLabel("快捷输入内容")
                    .textInputAutocapitalization(.never).autocorrectionDisabled()
            } else {
                Section("修饰键") {
                    Toggle("作为粘滞键（仅修饰键）", isOn: $isStickyModifier)
                        .onChange(of: isStickyModifier) { _, enabled in
                            if enabled && !control && !alt && !shift { shift = true }
                        }
                    HStack(spacing: 8) {
                        modifierButton("Ctrl", isOn: $control)
                        modifierButton("Alt", isOn: $alt)
                        modifierButton("Shift", isOn: $shift)
                    }
                    if let preview = previewCombination {
                        Text(isStickyModifier ? "当前粘滞键：\(preview.canonical)（单击生效，双击或长按锁定）" : "当前组合：\(preview.canonical)")
                            .font(.subheadline.monospaced())
                            .foregroundStyle(Color.accentColor)
                        if isDuplicateCombination {
                            Text("已有相同按键组合（\(preview.canonical)），仍可保存。")
                                .font(.caption)
                                .foregroundStyle(.orange)
                        }
                    } else {
                        Text(isStickyModifier ? "请至少勾选一个修饰键" : "请点选下方基础按键或输入单个字符")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }
                if !isStickyModifier {
                    Section("基础键") {
                        Picker("分类", selection: $category) {
                            ForEach(KeyCategory.allCases) { item in Text(item.rawValue).tag(item) }
                        }.pickerStyle(.segmented)
                        switch category {
                        case .letters:
                            LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 6), count: 6), spacing: 6) {
                                ForEach(Self.letterKeys, id: \.self) { letter in
                                    let selected = baseKey == 1 && character.lowercased() == letter.lowercased()
                                    keyGridButton(letter, selected: selected) {
                                        baseKey = 1
                                        character = letter.lowercased()
                                    }
                                }
                            }.padding(.vertical, 4)
                        case .symbols:
                            LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 6), count: 5), spacing: 6) {
                                ForEach(Self.symbolKeys, id: \.0) { title, value in
                                    let selected = baseKey == 1 && character == value
                                    keyGridButton(title, selected: selected) {
                                        baseKey = 1
                                        character = value
                                    }
                                }
                            }.padding(.vertical, 4)
                        case .special:
                            LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 6), count: 4), spacing: 6) {
                                ForEach(TerminalCustomShortcut.specialKeys, id: \.1) { item in
                                    let selected = baseKey == item.1
                                    keyGridButton(item.0, selected: selected) {
                                        baseKey = item.1
                                    }
                                }
                            }.padding(.vertical, 4)
                        }
                        if baseKey == 1 {
                            TextField("或手动输入单个字符，如 a、1、[", text: $character)
                                .textInputAutocapitalization(.never)
                                .autocorrectionDisabled()
                        }
                    }
                }
            }
            if isEditingExisting {
                Section {
                    Button("删除快捷键", role: .destructive) {
                        shortcuts.remove(original.id)
                        dismiss()
                    }
                }
            }
        }
        .navigationTitle(isEditingExisting ? "编辑快捷键" : "添加快捷键")
        .toolbar {
            ToolbarItem(placement: .cancellationAction) { Button("取消") { dismiss() } }
            ToolbarItem(placement: .confirmationAction) { Button("保存", action: save) }
        }
        .alert("无法保存快捷键", isPresented: Binding(get: { failure != nil }, set: { if !$0 { failure = nil } })) {
            Button("好", role: .cancel) { failure = nil }
        } message: { Text(failure ?? "") }
    }
    @ViewBuilder private func modifierButton(_ title: String, isOn: Binding<Bool>) -> some View {
        Button { isOn.wrappedValue.toggle() } label: {
            Text(title)
                .font(.subheadline.weight(.medium))
                .frame(maxWidth: .infinity, minHeight: 34)
                .background(isOn.wrappedValue ? Color.accentColor.opacity(0.22) : Color.secondary.opacity(0.12), in: RoundedRectangle(cornerRadius: 8))
                .overlay { RoundedRectangle(cornerRadius: 8).stroke(isOn.wrappedValue ? Color.accentColor : Color.secondary.opacity(0.35), lineWidth: isOn.wrappedValue ? 1.5 : 1) }
        }.buttonStyle(.plain)
    }
    @ViewBuilder private func keyGridButton(_ title: String, selected: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .font(.caption.monospaced())
                .lineLimit(1)
                .frame(maxWidth: .infinity, minHeight: 32)
                .background(selected ? Color.accentColor.opacity(0.22) : Color.secondary.opacity(0.10), in: RoundedRectangle(cornerRadius: 6))
                .overlay { RoundedRectangle(cornerRadius: 6).stroke(selected ? Color.accentColor : Color.secondary.opacity(0.3), lineWidth: selected ? 1.5 : 1) }
        }.buttonStyle(.plain)
    }
    @State private var failure: String?
    private func save() {
        var value = original
        value.kind = effectiveKind; value.label = label; value.text = text
        value.shift = shift; value.alt = alt; value.control = control
        if effectiveKind == .combination {
            value.key = baseKey
            value.scalar = baseKey == 1 ? (character.unicodeScalars.count == 1 ? character.unicodeScalars.first!.value : 0) : 0
        } else if effectiveKind == .stickyModifier {
            value.key = 0
            value.scalar = 0
        }
        do { try shortcuts.upsert(value); dismiss() } catch { failure = error.localizedDescription }
    }
}
