// SPDX-License-Identifier: GPL-3.0-only
import SwiftUI
import UIKit

struct CLIPage:View {
    @EnvironmentObject var product:ProductStore
    @AppStorage("terminal-font-size") private var fontSize=14.0
    private var tabs: [CLISessionTabItem] {
        product.orderedTerminals.map { terminal in
            .init(id: terminal.session.id,
                  computerName: product.pcs.first(where: { $0.id == terminal.session.pcID })?.name,
                  title: terminal.session.title, shell: terminal.session.shell)
        }
    }
    var body:some View{GeometryReader{geometry in
        if geometry.size.width>=850{HStack(spacing:0){list.frame(width:280);Divider();detail}}
        else{VStack(spacing:0){
            CLISessionTabStrip(items:tabs,selected:product.selectedCLI,
                onSelect:{product.selectCLI($0)},onClose:{product.closeView($0)})
            detail
        }}
    }.navigationTitle("CLI").navigationBarTitleDisplayMode(.inline)}
    private var list:some View{List(product.orderedTerminals,id:\.session.id){terminal in
        Button{product.selectCLI(terminal.session.id)}label:{
            VStack(alignment:.leading){
                Text(tabs.first(where:{$0.id==terminal.session.id})?.label ?? "电脑 · 终端").lineLimit(1).truncationMode(.middle)
                Text(terminal.status).font(.caption).foregroundStyle(.secondary)
            }.frame(maxWidth:.infinity,alignment:.leading).padding(.vertical,4)
        }
        .listRowBackground(product.selectedCLI==terminal.session.id ? Color.accentColor.opacity(0.15):Color.clear)
        .accessibilityAddTraits(product.selectedCLI==terminal.session.id ? .isSelected:[])
        .contextMenu{Button("关闭视图"){product.closeView(terminal.session.id)}}
    }}
    @ViewBuilder private var detail:some View{if let id=product.selectedCLI,let t=product.terminals[id]{TerminalDetailView(controller:t,fontSize:fontSize).id(t.session.id)}else{ContentUnavailableView("打开 CLI 会话",systemImage:"terminal",description:Text("从设备页面选择电脑上的会话。"))}}
}
struct TerminalDetailView:View {
    @ObservedObject var controller:TerminalController
    let fontSize:Double
    @EnvironmentObject var product:ProductStore
    @EnvironmentObject var shortcuts:TerminalShortcutStore
    @State private var confirmEnd = false
    @State private var showPaste = false
    @State private var showShortcutManager = false
    @AppStorage(TerminalController.autoFitPhoneWindowKey) private var autoFitPhoneWindow = true
    @State private var paste = ""
    @State private var resizeBusy = false
    @State private var resizeFeedback: String?
    @State private var showProtocolDiagnostic = false
    @State private var shellCommands: TerminalShellState?
    @State private var directoryPath: String?
    private var terminalPlatform: String { product.pcs.first(where: { $0.id == controller.session.pcID })?.platform ?? "" }
    var body:some View{VStack(spacing:0){
        HStack(spacing:6){Circle().fill(controller.error==nil ? .green:.orange).frame(width:7,height:7);Text(controller.session.title.isEmpty ? controller.session.shell:controller.session.title).font(.subheadline).lineLimit(1);Spacer();Menu{
            Button(controller.canInput ? "释放控制权":"请求控制权"){Task{do{if controller.canInput{try await controller.releaseControl()}else{try await controller.requestControl()}}catch{product.report(error)}}}.disabled(controller.frozen)
            Section("历史与目录") {
                Button("浏览滚回历史") { controller.browseHistory(by: max(1, (controller.frame?.rows ?? 24) - 1)) }.disabled(controller.frame == nil)
                Button("打开当前目录") {
                    do {
                        let state = try controller.shellState()
                        guard let path = TerminalShellState.localDirectory(state.currentDirectoryURI, platform: terminalPlatform) else {
                            throw ClientError.unavailable("Shell 尚未报告可打开的本地电脑目录。")
                        }
                        directoryPath = path
                    } catch { product.report(error) }
                }.disabled(controller.frame == nil || product.pcs.first(where:{$0.id==controller.session.pcID})?.canBrowseFiles != true)
                Button("Shell 命令记录") {
                    do { shellCommands = try controller.shellState() } catch { product.report(error) }
                }.disabled(controller.frame == nil)
            }
            Divider()
            Section("窗口尺寸"){
                if let frame=controller.frame{Button("\(frame.columns) 列 × \(frame.rows) 行"){}.disabled(true)}
                Toggle("打开时自动适配手机窗口", isOn: $autoFitPhoneWindow)
                Button("按手机窗口调整会话"){resizeWindow{try await controller.fitToPhone()}}.disabled(resizeBusy)
                Button(product.pcs.first(where:{$0.id==controller.session.pcID})?.platform == "macos" ? "恢复默认终端尺寸":"恢复电脑窗口尺寸"){resizeWindow{try await controller.restorePCWindow()}}.disabled(resizeBusy)
            }
            Divider()
            Button("粘贴"){showPaste=true}
            if controller.canTerminate && controller.error != nil {
                Button("重新连接会话"){Task{await product.open(controller.session)}}
                    .disabled(product.terminatingSessions.contains(controller.session.id))
            }
            if controller.canTerminate {
                Button("结束电脑上的会话",role:.destructive){confirmEnd=true}
                    .disabled(product.terminatingSessions.contains(controller.session.id))
            }
        }label:{HStack(spacing:4){Text(controller.status).font(.caption);Image(systemName:"cloud.fill")}.foregroundStyle(.secondary)}}.padding(.horizontal,8).frame(minHeight:34)
        if product.terminatingSessions.contains(controller.session.id) {
            ProgressView("正在结束会话…").controlSize(.small).font(.caption).padding(6)
        }
        if let resizeFeedback{Text(resizeFeedback).font(.caption2).foregroundStyle(.secondary).frame(maxWidth:.infinity,alignment:.leading).padding(.horizontal,8)}
        if let notice=controller.controlNotice{Text(notice).font(.caption).foregroundStyle(.secondary).padding(.horizontal,8).padding(.vertical,4)}
        if let error=controller.error{Text(error).font(.caption).foregroundStyle(.orange).padding(8)}
        if let diagnostic=controller.protocolDiagnostic {
            Button { showProtocolDiagnostic=true } label: {
                HStack(alignment:.top) {
                    Image(systemName:"exclamationmark.triangle")
                    VStack(alignment:.leading,spacing:3) {
                        Text("主机终端协议中断 · \(diagnostic.reason)").font(.caption)
                        Text(diagnostic.sequence).font(.caption.monospaced()).lineLimit(1).truncationMode(.middle)
                    }
                    Spacer(); Image(systemName:"chevron.right")
                }.frame(maxWidth:.infinity,alignment:.leading).padding(8)
            }.foregroundStyle(.orange).accessibilityIdentifier("terminal-protocol-diagnostic")
        } else if let notice=controller.hostEnd?.diagnosticNotice {
            Text(notice).font(.caption).foregroundStyle(.orange).padding(8)
        }
        if controller.frozen {
            HStack {
                Button("上一屏", systemImage: "chevron.up") { controller.browseHistory(by: max(1, (controller.frame?.rows ?? 24) - 1)) }
                    .labelStyle(.iconOnly).frame(minWidth:32,minHeight:32)
                    .disabled(controller.presentation.offset >= controller.presentation.availableRows)
                Text("历史 · \(controller.presentation.offset)/\(controller.presentation.availableRows) 行").font(.caption).lineLimit(1)
                Button("下一屏", systemImage: "chevron.down") { controller.browseHistory(by: -max(1, (controller.frame?.rows ?? 24) - 1)) }
                    .labelStyle(.iconOnly).frame(minWidth:32,minHeight:32)
                    .disabled(controller.presentation.offset == 0)
                Spacer()
                Button("返回实时尾部") { controller.endHistory() }
            }.font(.caption).padding(8)
        }
        TerminalSurface(controller:controller,fontSize:fontSize)
        shortcutDock.padding(4).background(.black)
    }.background(Color(red:8/255,green:12/255,blue:16/255))
    .confirmationDialog("结束电脑上的会话？",isPresented:$confirmEnd){Button("结束 SessionHost 与 Shell",role:.destructive){Task{do{try await product.terminate(controller.session)}catch{product.report(error)}}}}message:{Text("这会结束对应电脑进程，关闭视图不会执行此操作。")}
    .sheet(isPresented:$showProtocolDiagnostic) {
        if let diagnostic=controller.protocolDiagnostic { TerminalProtocolDiagnosticView(diagnostic:diagnostic) }
    }
    .sheet(isPresented:$showPaste){NavigationStack{Form{TextEditor(text:$paste).frame(minHeight:180);PasteButton(payloadType:String.self){items in paste=items.joined(separator:"\n")};Button("粘贴到当前终端"){Task{do{try await controller.paste(Data(paste.utf8));showPaste=false;paste=""}catch{product.report(error)}}}.disabled(!controller.canInput)}.navigationTitle("确认粘贴").toolbar{Button("取消"){showPaste=false}}}}
    .sheet(isPresented:Binding(get:{shellCommands != nil},set:{if !$0{shellCommands=nil}})) {
        if let shellCommands {
            NavigationStack {
                List {
                    if shellCommands.commands.isEmpty { Text("Shell 尚未报告命令记录。") }
                    ForEach(shellCommands.commands.reversed()) { command in
                        Button {
                            do { try controller.showShellCommand(command); self.shellCommands = nil }
                            catch { product.report(ClientError.unavailable("此命令的位置已不在保留历史中。")) }
                        } label: {
                            VStack(alignment:.leading,spacing:4) {
                                Text("#\(command.id) · \(command.phaseLabel)")
                                Text(TerminalShellState.localDirectory(command.currentDirectoryURI, platform: terminalPlatform) ?? command.currentDirectoryURI)
                                    .font(.caption).foregroundStyle(.secondary).lineLimit(2)
                            }
                        }.disabled(command.prompt.alternate || command.prompt.page != 1)
                    }
                }.navigationTitle("Shell 命令记录").toolbar { Button("关闭") { self.shellCommands = nil } }
            }
        }
    }
    .sheet(isPresented:Binding(get:{directoryPath != nil},set:{if !$0{directoryPath=nil}})) {
        if let directoryPath,let pc=product.pcs.first(where:{$0.id==controller.session.pcID}) {
            NavigationStack { RemoteFilesView(store:product.files,pc:pc,initialPath:directoryPath) }
        }
    }
    .sheet(isPresented: $showShortcutManager) {
        NavigationStack {
            ShortcutManagerView()
                .toolbar { ToolbarItem(placement: .cancellationAction) { Button("完成") { showShortcutManager = false } } }
        }
    }
    .onChange(of: autoFitPhoneWindow) { _, enabled in
        if enabled && controller.canInput && !resizeBusy {
            resizeWindow { try await controller.fitToPhone() }
        }
    }
    .onDisappear { controller.stickyModifiers.clearAll() }
    }
    private func resizeWindow(_ action:@escaping () async throws ->(columns:Int,rows:Int)){
        resizeBusy=true;resizeFeedback="正在等待电脑应用终端尺寸…"
        Task{do{let applied=try await action();resizeFeedback="电脑已应用 \(applied.columns) 列 × \(applied.rows) 行。"}catch{resizeFeedback=error.localizedDescription};resizeBusy=false}
    }
    private enum DockItem { case keyboard,paste,manageShortcuts,key(String,UInt32),custom(TerminalCustomShortcut)
        var id:String{switch self{case .keyboard:return"builtin:keyboard";case .paste:return"builtin:paste";case .manageShortcuts:return"builtin:manage";case .key(let label,_):return"builtin:\(label)";case .custom(let s):return"custom:\(s.id)"}}}
    @ViewBuilder private var shortcutDock:some View{
        if shortcuts.twoRows{
            let rows=TerminalShortcutLayout.balancedRows(shortcuts.customs)
            let top:[DockItem]=[.keyboard,.key("Esc",5),.key("⌫",3),.key("↑",12),.key("Del",6),.key("Ctrl+C",1)]+rows.top.map(DockItem.custom)+[.manageShortcuts]
            let bottom:[DockItem]=[.paste,.key("Tab",4),.key("←",14),.key("↓",13),.key("→",15),.key("Enter",2)]+rows.bottom.map(DockItem.custom)
            HStack(spacing: 3) {
                VStack(spacing: 3) {
                    stickyKey("Ctrl", state: controller.stickyModifiers.control, onTap: { controller.stickyModifiers.tapControl() }, onLongPress: { controller.stickyModifiers.longPressControl() })
                    stickyKey("Alt", state: controller.stickyModifiers.alt, onTap: { controller.stickyModifiers.tapAlt() }, onLongPress: { controller.stickyModifiers.longPressAlt() })
                }
                VStack(spacing:3){dock(top);dock(bottom)}
            }
        }else{
            let single:[DockItem]=[.keyboard,.key("Esc",5),.key("Tab",4),.key("Enter",2),.key("⌫",3),.key("Del",6),.key("←",14),.key("↑",12),.key("↓",13),.key("→",15),.key("Ctrl+C",1),.paste]+shortcuts.customs.map(DockItem.custom)+[.manageShortcuts]
            HStack(spacing: 3) {
                stickyKey("Ctrl", state: controller.stickyModifiers.control, onTap: { controller.stickyModifiers.tapControl() }, onLongPress: { controller.stickyModifiers.longPressControl() })
                stickyKey("Alt", state: controller.stickyModifiers.alt, onTap: { controller.stickyModifiers.tapAlt() }, onLongPress: { controller.stickyModifiers.longPressAlt() })
                dock(single)
            }
        }
    }
    @ViewBuilder private func stickyKey(_ title: String, state: StickyModifierState, flexibleWidth: Bool = false, onTap: @escaping () -> Void, onLongPress: @escaping () -> Void) -> some View {
        let active = controller.canInput && state != .off
        let locked = controller.canInput && state == .locked
        let accessibilityState: String = {
            switch state {
            case .off: return "\(title) 粘滞键（未激活）"
            case .armed: return "\(title) 粘滞键（单次生效）"
            case .locked: return "\(title) 粘滞键（已锁定）"
            }
        }()
        VStack(spacing: 1) {
            Text(title)
                .font(.system(size: 12, weight: active ? .bold : .regular, design: .monospaced))
                .lineLimit(1)
            if locked {
                Capsule().fill(Color.white).frame(width: 14, height: 2)
            }
        }
        .padding(.horizontal, flexibleWidth ? 7 : 0)
        .frame(minWidth: flexibleWidth ? 36 : nil, maxWidth: flexibleWidth ? 72 : nil, minHeight: 30)
        .frame(width: flexibleWidth ? nil : 36, height: 30)
        .foregroundStyle(locked ? Color.white : (active ? Color.accentColor : Color.secondary))
        .background(
            locked ? Color.accentColor : (active ? Color.accentColor.opacity(0.22) : Color.white.opacity(0.04)),
            in: RoundedRectangle(cornerRadius: 5)
        )
        .overlay {
            RoundedRectangle(cornerRadius: 5)
                .stroke(active ? Color.accentColor : Color.gray.opacity(0.5), lineWidth: active ? 1.5 : 1)
        }
        .opacity(controller.canInput ? 1 : 0.45)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(accessibilityState)
        .accessibilityAddTraits(.isButton)
        .onTapGesture { if controller.canInput { onTap() } }
        .onLongPressGesture(minimumDuration: 0.35) { if controller.canInput { onLongPress() } }
    }
    private func dock(_ values:[DockItem])->some View{ScrollView(.horizontal){HStack(spacing:3){ForEach(values,id:\.id){item in
        if case .custom(let shortcut) = item, shortcut.kind == .stickyModifier {
            stickyKey(
                shortcut.displayLabel,
                state: controller.stickyModifiers.state(control: shortcut.control, alt: shortcut.alt, shift: shortcut.shift),
                flexibleWidth: true,
                onTap: { controller.stickyModifiers.tap(control: shortcut.control, alt: shortcut.alt, shift: shortcut.shift) },
                onLongPress: { controller.stickyModifiers.longPress(control: shortcut.control, alt: shortcut.alt, shift: shortcut.shift) }
            )
        } else {
            let isManage: Bool = { if case .manageShortcuts = item { return true }; return false }()
            Button{switch item{
                case .paste:showPaste=true
                case .keyboard:NotificationCenter.default.post(name:.terminalShowKeyboard,object:controller.session.id)
                case .manageShortcuts:showShortcutManager=true
                case .key("Ctrl+C",_):
                    let ctrlC = TerminalCustomShortcut(id: "builtin-ctrl-c", label: "Ctrl+C", kind: .combination, text: "", key: 1, scalar: 99, shift: false, alt: false, control: true)
                    Task{do{try await controller.dispatch(ctrlC)}catch{product.report(error)}}
                case .key(_,let code):Task{do{try await controller.key(code)}catch{product.report(error)}}
                case .custom(let shortcut):Task{do{try await controller.dispatch(shortcut)}catch{product.report(error)}}
            }}label:{switch item{
                case .keyboard:Image(systemName:"keyboard").frame(width:24,height:30)
                case .paste:Text("粘贴").font(.system(size:13,design:.monospaced)).frame(minWidth:24,minHeight:30)
                case .manageShortcuts:Image(systemName:"plus").frame(width:24,height:30).accessibilityLabel("管理快捷键")
                case .key(let label,_):Text(label).font(.system(size:13,design:.monospaced)).frame(minWidth:24,minHeight:30)
                case .custom(let shortcut):Text(shortcut.displayLabel).font(.system(size:13,design:.monospaced)).lineLimit(1).frame(minWidth:24,maxWidth:72,minHeight:30)
            }}.padding(.horizontal,7).foregroundStyle(.secondary).background(Color.white.opacity(0.04),in:RoundedRectangle(cornerRadius:5)).overlay{RoundedRectangle(cornerRadius:5).stroke(.gray.opacity(0.5))}.disabled(!isManage && !controller.canInput)
        }
    }}}.scrollIndicators(.hidden)}
}
private extension TerminalShellCommand {
    var phaseLabel: String {
        switch phase {
        case .prompt, .input: return "输入中"
        case .output: return "运行中"
        case .completed: return exitCode.map { "退出码 \($0)" } ?? "已结束"
        case .interrupted: return "已中断"
        }
    }
}
extension Notification.Name{static let terminalShowKeyboard=Notification.Name("TermLinkTerminalShowKeyboard")}

/// Only a validated, recipient-local diagnostic can reach this sheet.
struct TerminalProtocolDiagnosticView: View {
    let diagnostic: TerminalProtocolDiagnostic
    @Environment(\.dismiss) private var dismiss
    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment:.leading,spacing:12) {
                    Text("电脑终端已停止输入，保留最后已提交的画面。诊断仅在本设备展示；复制后可自行交给支持人员。")
                        .font(.callout).foregroundStyle(.secondary)
                    Text("类别：\(diagnostic.category)\n原因：\(diagnostic.reason)")
                    Text(diagnostic.sequence).font(.body.monospaced())
                    Divider()
                    Text(diagnostic.text).font(.caption.monospaced()).textSelection(.enabled)
                }.frame(maxWidth:.infinity,alignment:.leading).padding()
            }.navigationTitle("主机终端诊断").navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement:.cancellationAction) { Button("关闭") { dismiss() } }
                    ToolbarItem(placement:.confirmationAction) {
                        Button("复制诊断",systemImage:"doc.on.doc") { UIPasteboard.general.string=diagnostic.text }
                    }
                }
        }
    }
}
