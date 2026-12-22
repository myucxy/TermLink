// SPDX-License-Identifier: GPL-3.0-only
import SwiftUI
import PhotosUI
import AVFoundation
import UniformTypeIdentifiers

struct AIPage:View {
    @ObservedObject var workspace:AIWorkspace
    @EnvironmentObject var product:ProductStore
    @State private var create=false
    @State private var history=false
    @State private var collapsedGroups:Set<String>=[]
    private var activeSession:AIConversation? {
        guard let id=workspace.selected,let session=workspace.conversations[id],
              !workspace.unavailable.contains(session.pcID),
              !workspace.requiresHostUpgrade(session.pcID,agent:session.raw["agentId"].string) else { return nil }
        return session
    }
    var body:some View{GeometryReader{geometry in
        if geometry.size.width>=850 {
            HStack(spacing:0){
                sessionList(split:true).frame(width:320)
                Divider()
                if let session=activeSession {
                    AIConversationView(workspace:workspace,session:session,showBackButton:false)
                } else {
                    ContentUnavailableView("选择一个 AI 对话",systemImage:"sparkles",description:Text("从左侧列表选择会话，或点击“新建”开始对话。"))
                }
            }
        } else {
            if let session=activeSession {
                AIConversationView(workspace:workspace,session:session,showBackButton:true)
            } else {
                sessionList(split:false)
            }
        }
    }
    .navigationTitle("AI").navigationBarTitleDisplayMode(.inline).task{await workspace.refreshAll()}
    .sheet(isPresented:$create){NavigationStack{AICreateView(workspace:workspace)}}
    .sheet(isPresented:$history){NavigationStack{AINativeHistoryView(workspace:workspace)}}
    .aiArtifactDownloads(workspace:workspace)}

    private func sessionList(split:Bool)->some View{
        List{
            ForEach(product.pcs.filter{$0.capabilities.contains("ai_agent_v1")}){pc in
                let pcSessions = workspace.conversations.values.filter{
                    $0.pcID==pc.id && (!workspace.attentionOnly || !$0.pending.isEmpty) &&
                    (workspace.search.isEmpty || ($0.title+$0.directory+$0.agent).localizedCaseInsensitiveContains(workspace.search))
                }.sorted{a,b in let ap=workspace.pinned.contains(a.id),bp=workspace.pinned.contains(b.id);return ap != bp ? ap:a.title<b.title}
                let grouped = Dictionary(grouping: pcSessions, by: { s in
                    let raw = s.raw["agentId"].string.lowercased()
                    return raw.isEmpty ? s.agent.lowercased() : raw
                })
                let agentKeys = grouped.keys.sorted()
                Section(pc.name){
                    ForEach(agentKeys, id:\.self){agentKey in
                        let items = grouped[agentKey] ?? []
                        let groupKey = "\(pc.id.uuidString):\(agentKey)"
                        let groupName = items.first?.agent ?? agentKey
                        DisclosureGroup(
                            isExpanded: Binding(
                                get: { !collapsedGroups.contains(groupKey) },
                                set: { expanded in if expanded { collapsedGroups.remove(groupKey) } else { collapsedGroups.insert(groupKey) } }
                            )
                        ){
                            ForEach(items){session in
                                Button{workspace.open(session)}label:{
                                    HStack{
                                        VStack(alignment:.leading,spacing:2){
                                            Text(session.title).lineLimit(1)
                                            Text(aiLocalizedSessionState(session.state)).font(.caption).foregroundStyle(aiSessionStateColor(session.state))
                                        }
                                        Spacer()
                                        if !session.pending.isEmpty{Image(systemName:"exclamationmark.bubble").foregroundStyle(.orange)}
                                    }
                                }
                                .listRowBackground(split && workspace.selected == session.id ? Color.accentColor.opacity(0.14) : Color.clear)
                                .disabled(workspace.unavailable.contains(pc.id) || workspace.requiresHostUpgrade(pc.id,agent:session.raw["agentId"].string))
                            }
                        } label: {
                            HStack(spacing:8){
                                AgentIcon(agent:agentKey)
                                Text(groupName).font(.subheadline.weight(.medium))
                                Spacer()
                                Text("\(items.count)").font(.caption).foregroundStyle(.secondary)
                            }
                        }
                    }
                    if workspace.requiresHostUpgrade(pc.id){
                        Label{Text("请升级电脑端以使用 ZCode 原生会话。").font(.caption).foregroundStyle(.secondary)}icon:{AgentIcon(agent:"zcode")}
                    }
                }
            }
            if workspace.catalogs.isEmpty{ContentUnavailableView("开始一段 AI 对话",systemImage:"sparkles",description:Text("从在线电脑中选择已检测的 AI Agent。"))}
        }
        .searchable(text:$workspace.search)
        .refreshable{await workspace.refreshAll()}
        .toolbar{
            Button(workspace.attentionOnly ? "全部":"待处理",systemImage:"exclamationmark.bubble"){workspace.attentionOnly.toggle()}
            Button("历史",systemImage:"clock"){history=true}
            Button("新建",systemImage:"plus"){create=true}
        }
    }
}

private func aiLocalizedSessionState(_ state:String)->String {
    switch state {
    case "starting": return "启动中"
    case "idle": return "就绪"
    case "running": return "生成中"
    case "exited": return "已结束"
    case "interrupted": return "已中断"
    case "suspended": return "可恢复"
    default: return state
    }
}
private func aiSessionStateColor(_ state:String)->Color {
    switch state {
    case "running": return .accentColor
    case "idle": return .green
    case "interrupted": return .orange
    default: return .secondary
    }
}
struct AgentIcon:View {
    let agent:String
    private var name:String{AgentBrand.asset(agent) ?? ""}
    var body:some View{if name.isEmpty{Image(systemName:"bubble.left.and.bubble.right").frame(width:22,height:22)}else{Image(name).resizable().scaledToFit().frame(width:22,height:22).foregroundStyle(.primary)}}
}
struct AIConversationView:View {
    @ObservedObject var workspace:AIWorkspace
    let session:AIConversation
    var showBackButton:Bool = true
    @EnvironmentObject var product:ProductStore
    @State private var showFiles=false
    @State private var showModels=false
    @State private var confirmEnd=false
    @State private var rename=false
    @State private var title=""
    @State private var confirmForget=false
    @State private var showPhotos=false
    @State private var showCamera=false
    @State private var showComputerFiles=false
    @State private var photo:PhotosPickerItem?
    @State private var pendingMode:JSONValue?
    private var blocked:Bool{!session.canControl || workspace.busy.contains(session.pcID) || workspace.uncertain[session.pcID] != nil}
    private var isUnavailable:Bool{workspace.unavailable.contains(session.pcID)}
    var body:some View{VStack(spacing:0){HStack(spacing:4){
        if showBackButton {
            Button{workspace.selected=nil}label:{Image(systemName:"arrow.left").font(.system(size:16,weight:.medium)).frame(minWidth:44,minHeight:44).contentShape(Rectangle())}.accessibilityLabel("返回对话列表")
        }
        VStack(alignment:.leading,spacing:1){Text(session.title).font(.subheadline).lineLimit(1);Text(session.agent+" · "+(product.pcs.first{$0.id==session.pcID}?.name ?? "电脑")+" · "+session.directory).font(.caption2).foregroundStyle(.secondary).lineLimit(1)}.padding(.leading,showBackButton ? 0 : 8)
        Spacer()
        Menu{
        Button("重新确认连接"){Task{do{try await workspace.refresh(session.pcID,session:session.id);_=try await workspace.mutate(pc:session.pcID,action:"control",session:session)}catch{product.report(error)}}}
        if session.capabilities["resume"].bool{Button("恢复会话"){action("resume")}}
        if session.capabilities["fork"].bool{Button("分叉会话"){action("fork")}.disabled(blocked || session.state != "idle" || !session.pending.isEmpty)}
        Button("导出 Markdown"){Task{do{try await workspace.exportMarkdown(session)}catch{product.report(error)}}}.disabled(!session.capabilities["history"].bool)
        Button("重命名"){title=session.title;rename=true}.disabled(blocked)
        Button(workspace.pinned.contains(session.id) ? "取消置顶":"置顶"){workspace.togglePin(session.id)}
        if ["exited","interrupted","suspended"].contains(session.state),session.capabilities["history"].bool{Button("删除电脑历史",role:.destructive){confirmForget=true}.disabled(workspace.busy.contains(session.pcID) || workspace.uncertain[session.pcID] != nil)}
        Button("关闭视图"){workspace.closeView(session.id)};Button("结束对话",role:.destructive){confirmEnd=true}.disabled(blocked)
    }label:{Image(systemName:isUnavailable ? "cloud.slash":"cloud.fill").font(.system(size:16)).foregroundStyle(isUnavailable ? .orange : .secondary).frame(minWidth:44,minHeight:44).contentShape(Rectangle())}.accessibilityLabel("会话菜单")}.padding(.horizontal,4)
        Divider();AIWebConversation(workspace:workspace,session:session)
        if workspace.uncertain[session.pcID] != nil{HStack{Text("请求结果待确认").font(.caption);Button("查询结果"){Task{do{try await workspace.retryUncertain(session.pcID)}catch{product.report(error)}}}}}
        VStack(spacing:0){
            ForEach(workspace.queued[session.id] ?? []){item in HStack{Text(item.restored ? "已恢复 · 请取回后发送":item.failed ? "发送待确认 · 请取回":"待发送 · "+item.text).lineLimit(1).font(.caption);Spacer();Button("取回"){do{try workspace.recoverQueued(session.id,id:item.id)}catch{product.report(error)}}}}
            ScrollView(.horizontal){HStack{ForEach(workspace.references[session.id] ?? [],id:\.self){path in HStack{Text("@"+(path as NSString).lastPathComponent);Button("移除",systemImage:"xmark"){workspace.references[session.id]?.removeAll{$0==path};workspace.persist()}}.font(.caption).padding(6).background(.quaternary,in:Capsule())}}}
            ScrollView(.horizontal){HStack{ForEach(workspace.attachments[session.id] ?? []){item in
                AIAttachmentChip(item:item,canRetry:workspace.canRetryUpload(session,id:item.id),
                    canRemove:item.status != "uploading" && !workspace.busy.contains(session.pcID) && workspace.uncertain[session.pcID]==nil,
                    retry:{Task{do{try await workspace.retryUpload(session,id:item.id)}catch{product.report(error)}}},
                    remove:{Task{do{try await workspace.removeAttachment(session,id:item.id)}catch{product.report(error)}}})
            }}}
            ZStack(alignment:.topLeading){
                TextEditor(text:Binding(get:{workspace.drafts[session.id] ?? ""},set:{workspace.updateDraft(session.id, text: $0)})).frame(minHeight:40,maxHeight:100).padding(.horizontal,6).scrollContentBackground(.hidden).disabled(blocked).accessibilityLabel("输入消息")
                if (workspace.drafts[session.id] ?? "").isEmpty {
                    Text(session.canControl ? "输入消息…" : "请在云朵菜单重新确认连接")
                        .font(.body).foregroundStyle(.secondary.opacity(0.75))
                        .padding(.horizontal,11).padding(.top,8)
                        .allowsHitTesting(false)
                }
            }
            HStack(spacing:2){
                Menu{if session.capabilities["attachments"].bool{Button("文件"){showFiles=true};Button("照片"){showPhotos=true};if UIImagePickerController.isSourceTypeAvailable(.camera){Button("拍摄照片"){Task{if await AVCaptureDevice.requestAccess(for:.video){showCamera=true}else{product.report(ClientError.unavailable("未获得相机权限，可在系统设置中允许访问。"))}}}};Button("电脑文件"){showComputerFiles=true}};if session.state=="running"{Button("加入待发队列"){do{try workspace.enqueue(session)}catch{product.report(error)}};if session.capabilities["steer"].bool{Button("补充当前任务"){action("steer",extra:["text":.string(workspace.drafts[session.id] ?? "")])}}}}label:{Image(systemName:"plus").font(.system(size:17,weight:.regular)).foregroundStyle(.secondary).frame(minWidth:40,minHeight:40).contentShape(Rectangle())}.disabled(blocked).accessibilityLabel("添加附件或引用")
                Menu{ForEach(session.capabilities["configuration"]["permissionModes"].array,id:\.self){mode in Button(mode["label"].string.isEmpty ? mode["id"].string:mode["label"].string){if mode["requiresConfirmation"] != .bool(false),mode["id"] != session.raw["permissionMode"]{pendingMode=mode}else{configure(mode)}}}}label:{HStack(spacing:3){Text(session.raw["permissionMode"].string.isEmpty ? "授权方式":session.raw["permissionMode"].string).font(.caption).lineLimit(1);Image(systemName:"chevron.down").font(.system(size:9))}.foregroundStyle(.secondary).padding(.horizontal,6).frame(minHeight:36).contentShape(Rectangle())}.disabled(blocked || session.state != "idle" || !session.pending.isEmpty || !session.capabilities["configuration"]["permissionSwitch"].bool)
                Spacer()
                Button{showModels=true}label:{HStack(spacing:3){Text(session.raw["modelId"].string.isEmpty ? "默认模型":session.raw["modelId"].string).font(.caption).lineLimit(1);Image(systemName:"chevron.down").font(.system(size:9))}.foregroundStyle(.secondary).padding(.horizontal,6).frame(minHeight:36).contentShape(Rectangle())}
                Button{Task{do{if session.state=="running"{_=try await workspace.mutate(pc:session.pcID,action:"interrupt",session:session)}else{try await workspace.send(session)}}catch{product.report(error)}}}label:{
                    Image(systemName:session.state=="running" ? "stop.fill":"arrow.up")
                        .font(.system(size:13,weight:.semibold))
                        .foregroundStyle(.white)
                        .frame(width:30,height:30)
                        .background(blocked ? Color.secondary.opacity(0.35) : (session.state=="running" ? Color.red : Color.accentColor), in: Circle())
                        .frame(minWidth:40,minHeight:40)
                        .contentShape(Rectangle())
                }.disabled(blocked).accessibilityLabel(session.state=="running" ? "停止生成" : "发送消息")
            }.padding(.horizontal,4)
        }.background(Color(uiColor:.secondarySystemBackground),in:RoundedRectangle(cornerRadius:12)).overlay{RoundedRectangle(cornerRadius:12).stroke(.secondary.opacity(0.3))}.padding(.horizontal,8).padding(.vertical,4)
    }.fileImporter(isPresented:$showFiles,allowedContentTypes:[.data],allowsMultipleSelection:false){result in Task{do{guard let url=try result.get().first else{return};try await workspace.upload(session,url:url)}catch{product.report(error)}}}
    .sheet(isPresented:$showModels){NavigationStack{AIModelView(workspace:workspace,session:session)}}
    .sheet(isPresented:$showComputerFiles){NavigationStack{AIComputerFilePicker(workspace:workspace,pc:session.pcID,initialPath:session.directory){path in do{try workspace.addReference(session,path:path)}catch{product.report(error)}}}}
    .photosPicker(isPresented:$showPhotos,selection:$photo,matching:.images)
    .task(id:photo){guard let photo else{return};do{if let file=try await photo.loadTransferable(type:AIPhotoFile.self){await uploadLocalPhoto(.success(file.url))}}catch{product.report(error)};self.photo=nil}
    .sheet(isPresented:$showCamera){AICameraView{result in showCamera=false;Task{await uploadLocalPhoto(result)}}.ignoresSafeArea()}
    .sheet(isPresented:Binding(get:{workspace.exportURL != nil},set:{if !$0{workspace.exportURL=nil}})){if let url=workspace.exportURL{ActivityShareView(url:url)}}
    .sheet(isPresented:Binding(get:{workspace.directoryLocation != nil},set:{if !$0{workspace.directoryLocation=nil}})){if let location=workspace.directoryLocation,let pc=product.pcs.first(where:{$0.id==location.0}){NavigationStack{RemoteFilesView(store:product.files,pc:pc,initialPath:location.1)}}}
    .alert("使用浏览器打开链接？",isPresented:Binding(get:{workspace.externalLink != nil},set:{if !$0{workspace.externalLink=nil}})){Button("取消",role:.cancel){workspace.externalLink=nil};Button("打开"){if let url=workspace.externalLink{UIApplication.shared.open(url)};workspace.externalLink=nil}}message:{Text(workspace.externalLink?.host ?? "")}
    .alert("切换 Agent 授权方式",isPresented:Binding(get:{pendingMode != nil},set:{if !$0{pendingMode=nil}})){Button("取消",role:.cancel){pendingMode=nil};Button("确认切换"){guard let mode=pendingMode else{return};pendingMode=nil;configure(mode,confirmed:true)}}message:{Text(pendingMode?["description"].string ?? "设置由 Agent 原生处理，请确认权限范围。")}
    .confirmationDialog("结束电脑上的 AI 对话？",isPresented:$confirmEnd){Button("结束对话",role:.destructive){action("end")}}
    .confirmationDialog("删除电脑上的这段 AI 历史？",isPresented:$confirmForget){Button("删除历史",role:.destructive){Task{do{try await workspace.forget(session)}catch{product.report(error)}}}}message:{Text("此操作会删除 TermLink 在电脑上保留的该会话记录。")}
    .alert("重命名对话",isPresented:$rename){TextField("名称",text:$title);Button("取消",role:.cancel){};Button("保存"){action("rename",extra:["text":.string(String(title.prefix(80)))])}}
    .task(id:session.id){
        let renewer = Task {
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(45))
                guard !Task.isCancelled, let latest = workspace.conversations[session.id] else { continue }
                await workspace.renewControl(latest)
            }
        }
        defer { renewer.cancel() }
        var consecutiveFailures = 0
        while !Task.isCancelled{
            do{
                let live = workspace.conversations[session.id] ?? session
                if live.capabilities["watch"].bool {
                    try await workspace.refresh(live.pcID, session: live.id, watch: true)
                    consecutiveFailures = 0
                    try await Task.sleep(for: .milliseconds(150))
                } else {
                    try await Task.sleep(for: .seconds(1))
                    try await workspace.refresh(live.pcID, session: live.id)
                    consecutiveFailures = 0
                }
            }catch is CancellationError{return}
            catch{
                consecutiveFailures += 1
                if consecutiveFailures >= 3 {
                    workspace.markUnavailable(session.pcID)
                    return
                }
                try? await Task.sleep(for: .seconds(min(4, consecutiveFailures)))
            }
        }
    }}
    private func configure(_ mode:JSONValue,confirmed:Bool=false){Task{do{try await workspace.configure(session,mode:mode["id"].string,confirmed:confirmed ? mode["id"].string:nil)}catch{product.report(error)}}}
    private func uploadLocalPhoto(_ result:Result<URL,Error>) async{do{let url=try result.get();defer{try? FileManager.default.removeItem(at:url)};try await workspace.upload(session,url:url)}catch ClientError.cancelled{}catch{product.report(error)}}
    private func action(_ action:String,extra:[String:JSONValue]=[:]){Task{do{_=try await workspace.mutate(pc:session.pcID,action:action,session:session,extra:extra)}catch{product.report(error)}}}
}
private struct AIAttachmentChip: View {
    let item: AIStagedAttachment
    let canRetry: Bool
    let canRemove: Bool
    let retry: () -> Void
    let remove: () -> Void
    private var status: String {
        switch item.status {
        case "ready": return "就绪"
        case "failed": return "上传失败"
        case "paused": return "已暂停"
        case "restored": return "已恢复 · 待重试"
        default: return "\(item.sent * 100 / max(1, item.size))%"
        }
    }
    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack {
                Text(item.name + " · " + status).lineLimit(1)
                if item.status != "ready" && item.status != "uploading" {
                    Button("重试上传", action: retry).disabled(!canRetry)
                }
                Button("移除", systemImage: "xmark", action: remove).disabled(!canRemove)
            }
            if let error = item.error { Text(error).foregroundStyle(.secondary).lineLimit(2) }
        }.font(.caption).frame(maxWidth: 300).padding(8).background(.quaternary, in: RoundedRectangle(cornerRadius: 10))
    }
}

struct AICreateView:View {
    @ObservedObject var workspace:AIWorkspace
    var initialLocation: AICreateLocation?
    var onCreated: (() -> Void)?
    @EnvironmentObject var product:ProductStore
    @Environment(\.dismiss) private var dismiss
    @State private var pc:UUID?
    @State private var agent=""
    @State private var directory=""
    @State private var managed=false
    @State private var mode=""
    @State private var model=""
    @State private var provider=""
    @State private var effort=""
    @State private var confirmed=""
    @State private var loading=false
    @State private var browse=false
    @State private var candidate:JSONValue?
    @State private var modelCatalog:JSONValue = .null
    @State private var initialized = false
    @State private var showRuntimeAuthentication=false
    private var computers: [PC] { product.pcs.filter(AICreateLocation.eligible) }
    private var agents:[JSONValue]{workspace.catalogs[pc ?? UUID()]?["agents"].array.filter{AgentBrand.available($0)} ?? []}
    private var configuration:JSONValue{agents.first(where:{$0["id"].string==agent})?["configuration"] ?? .null}
    var body:some View{
        Form{
            Picker("电脑",selection:$pc){
                Text("选择在线电脑").tag(Optional<UUID>.none)
                if let pc, !computers.contains(where:{$0.id==pc}) { Text("所选电脑当前不可用").tag(Optional(pc)) }
                ForEach(computers){pc in Text(pc.name).tag(Optional(pc.id))}
            }
            Picker("AI Agent",selection:$agent){Text("选择 AI Agent").tag("");ForEach(agents,id:\.self){a in Label{Text(a["name"].string)}icon:{AgentIcon(agent:a["id"].string)}.tag(a["id"].string)}}
            if let selected=agents.first(where:{$0["id"].string==agent}) {
                Text(AIRuntimeAuthentication.summary(pc.flatMap{workspace.runtimeAuthentications[$0]?[agent]} ?? selected["runtimeAuthentication"])).font(.caption).foregroundStyle(.secondary)
                Button("检查模型授权"){showRuntimeAuthentication=true}.disabled(pc==nil)
            }
            if let pc,workspace.requiresHostUpgrade(pc){Text("请升级电脑端以使用 ZCode 原生会话。").font(.caption).foregroundStyle(.secondary)}
            Toggle("使用托管工作目录",isOn:$managed)
            if !managed{TextField("电脑工作目录",text:$directory).textInputAutocapitalization(.never).autocorrectionDisabled()}
            if !managed,pc != nil{Button("浏览电脑目录"){browse=true}}
            if configuration["permissionSwitch"].bool{
                Menu{ForEach(configuration["permissionModes"].array,id:\.self){option in Button(option["label"].string.isEmpty ? option["id"].string:option["label"].string){if option["requiresConfirmation"] != .bool(false){candidate=option}else{mode=option["id"].string;confirmed=""}}}}label:{LabeledContent("授权方式",value:mode.isEmpty ? "Agent 默认":mode)}
            }
            if configuration["modelListing"].bool{
                Button(loading ? "检测中…":"检测模型"){loadModels()}.disabled(loading || agent.isEmpty)
                Picker("模型",selection:Binding<JSONValue>(get:{modelCatalog["models"].array.first(where:{$0["modelId"].string==model && $0["providerId"].string==provider}) ?? .null},set:{value in model=value["modelId"].string;provider=value["providerId"].string;effort=""})){
                    Text("Agent 默认").tag(JSONValue.null);ForEach(modelCatalog["models"].array,id:\.self){item in Text(item["name"].string.isEmpty ? item["modelId"].string:item["name"].string).tag(item)}
                }
            }
            if !reasoning["options"].array.isEmpty{
                Picker("推理强度",selection:$effort){Text("默认").tag("");ForEach(reasoning["options"].array,id:\.self){item in Text(item["value"].string).tag(item["value"].string)}}
            }
            if let pc,workspace.uncertain[pc] != nil{Button("查询上次创建结果"){Task{do{try await workspace.retryUncertain(pc);dismiss()}catch{product.report(error)}}}}
            Button("创建对话"){guard let pc else{return};Task{do{
                guard computers.contains(where:{$0.id==pc}) else{throw ClientError.readOnly}
                let selectedMode = mode.isEmpty ? (configuration["permissionModes"].array.first?["id"].string ?? "ask") : mode
                var options:[String:JSONValue]=["directoryMode":.string(managed ? "managed":"custom"),"permissionMode":.string(selectedMode.isEmpty ? "ask" : selectedMode),"modelId":.string(model),"providerId":.string(provider),"reasoningEffort":.string(effort)]
                if !confirmed.isEmpty{options["confirmedPermissionMode"] = .string(confirmed)}
                try await workspace.create(pc:pc,agent:agent,directory:managed ? "":directory,options:options);onCreated?();dismiss()
            }catch{product.report(error)}}}.disabled(pc==nil || !computers.contains(where:{$0.id==pc}) || agent.isEmpty || (!managed && directory.trimmingCharacters(in:.whitespacesAndNewlines).isEmpty) || pc.map{workspace.busy.contains($0) || workspace.uncertain[$0] != nil}==true)
        }.navigationTitle("新建 AI 对话").toolbar{Button("取消"){dismiss()}}
        .task {
            guard !initialized else{return};initialized=true
            await workspace.refreshAll()
            pc=initialLocation?.pcID ?? computers.first?.id;selectPC()
        }.onChange(of:pc){_,_ in selectPC()}.onChange(of:agent){_,_ in resetOptions()}
        .onChange(of:workspace.catalogs[pc ?? UUID()] ?? .null){_,_ in
            if !agents.contains(where:{$0["id"].string==agent}){agent=agents.first?["id"].string ?? "";resetOptions()}
        }
        .sheet(isPresented:$browse){if let pc{NavigationStack{AIComputerFilePicker(workspace:workspace,pc:pc,initialPath:directory,selectFile:false){directory=$0}}}}
        .sheet(isPresented:$showRuntimeAuthentication){if let pc,let selected=agents.first(where:{$0["id"].string==agent}){NavigationStack{AIRuntimeAuthenticationView(workspace:workspace,pc:pc,agent:agent,descriptor:selected["runtimeAuthentication"])}}}
        .alert("确认 Agent 授权范围",isPresented:Binding(get:{candidate != nil},set:{if !$0{candidate=nil}})){
            Button("取消",role:.cancel){candidate=nil};Button("确认使用"){guard let option=candidate else{return};mode=option["id"].string;confirmed=mode;candidate=nil}
        }message:{Text(candidate?["description"].string ?? "请确认 Agent 原生权限设置。")}
    }
    private var reasoning:JSONValue{let selected=modelCatalog["models"].array.first(where:{$0["modelId"].string==model && $0["providerId"].string==provider})?["reasoning"] ?? .null;return selected == .null ? modelCatalog["reasoning"]:selected}
    private func selectPC(){
        agent=agents.first?["id"].string ?? ""
        if let initialLocation,initialLocation.pcID==pc{directory=initialLocation.directory;managed=false}
        else{directory=workspace.catalogs[pc ?? UUID()]?["defaultDirectory"].string ?? "";managed=workspace.catalogs[pc ?? UUID()]?["directoryMode"].string=="managed"}
        resetOptions()
    }
    private func resetOptions(){mode="";confirmed="";model="";provider="";effort="";modelCatalog = .null}
    private func loadModels(){guard let pc else{return};let requested=agent;loading=true;Task{defer{loading=false};do{let value=try await workspace.modelCatalog(pc:pc,agent:requested);guard self.pc==pc,agent==requested else{return};modelCatalog=value}catch{product.report(error)}}}
}
struct AINativeHistoryView:View {
    @ObservedObject var workspace:AIWorkspace
    @EnvironmentObject var product:ProductStore
    @Environment(\.dismiss) private var dismiss
    @State private var pc:UUID?
    @State private var agent=""
    @State private var entries:[JSONValue]=[]
    @State private var cursor=""
    @State private var loading=false
    private var agents:[JSONValue]{workspace.catalogs[pc ?? UUID()]?["agents"].array.filter{$0["nativeHistory"].bool && AgentBrand.available($0)} ?? []}
    var body:some View{Form{Picker("电脑",selection:$pc){ForEach(product.pcs.filter{$0.online}){p in Text(p.name).tag(Optional(p.id))}};Picker("Agent",selection:$agent){ForEach(agents,id:\.self){a in Text(a["name"].string).tag(a["id"].string)}};Text("读取已选电脑与 Agent 的本机历史。继续对话会创建 TermLink 可管理的会话。").font(.caption).foregroundStyle(.secondary);Button("获取电脑历史"){load(next:false)}.disabled(loading || agent.isEmpty);ForEach(entries,id:\.self){entry in Button{guard let pc else{return};Task{do{let r=try await workspace.mutate(pc:pc,action:"import-native",extra:["agentId":.string(agent),"requestId":entry["nativeId"]]);if let s=workspace.conversations[r["session"]["id"].string]{workspace.open(s);dismiss()}}catch{product.report(error)}}}label:{HStack(spacing:10){AgentIcon(agent:agent);VStack(alignment:.leading,spacing:2){Text(entry["title"].string.isEmpty ? "未命名对话" : entry["title"].string).foregroundStyle(.primary).lineLimit(2);let subtitle=historySubtitle(entry);if !subtitle.isEmpty{Text(subtitle).font(.caption).foregroundStyle(.secondary).lineLimit(1)}}}}};if !cursor.isEmpty{Button("加载更多"){load(next:true)}.disabled(loading)}}.navigationTitle("电脑 AI 历史").toolbar{Button("关闭"){dismiss()}}.onAppear{pc=product.pcs.first{$0.online}?.id;agent=agents.first?["id"].string ?? ""}.onChange(of:pc){_,_ in agent=agents.first?["id"].string ?? "";entries=[];cursor=""}.onChange(of:agent){_,_ in entries=[];cursor=""}}
    private func historySubtitle(_ entry:JSONValue)->String{
        var parts:[String]=[]
        let updated=entry["updatedAtMs"].integer
        if updated>0{
            let date=Date(timeIntervalSince1970:Double(updated)/1000.0)
            parts.append(date.formatted(date:.abbreviated,time:.shortened))
        }
        let dir=entry["directory"].string
        if !dir.isEmpty{parts.append(dir)}
        return parts.joined(separator:" · ")
    }
    private func load(next:Bool){guard let pc else{return};let requested=agent;loading=true;Task{defer{loading=false};do{let page=try await workspace.nativeHistory(pc:pc,agent:requested,cursor:next ? cursor:"");guard self.pc==pc,agent==requested,page["sessions"].array.count<=500 else{return};entries=next ? entries+page["sessions"].array:page["sessions"].array;cursor=page["nextCursor"].string}catch{product.report(error)}}}
}
