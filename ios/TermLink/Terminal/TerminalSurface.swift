// SPDX-License-Identifier: GPL-3.0-only
import SwiftUI
import UIKit

struct TerminalSurface: UIViewRepresentable {
    @ObservedObject var controller:TerminalController
    var fontSize:CGFloat
    func makeUIView(context:Context)->NativeTerminalView{let v=NativeTerminalView();bind(v);return v}
    func updateUIView(_ view:NativeTerminalView,context:Context){bind(view);view.frameValue=controller.frame;view.inputAllowed=controller.canInput;view.fontSize=fontSize;view.setNeedsDisplay()}
    private func bind(_ view:NativeTerminalView){
        let sessionChanged = view.sessionID != controller.session.id
        view.sessionID=controller.session.id
        view.onHistoryScroll={ [weak controller] rows in controller?.browseHistory(by:rows) }
        view.onResize={ [weak controller] columns,rows,w,h in controller?.fit(columns:columns,rows:rows,cellWidth:w,cellHeight:h) }
        view.sendText={ [weak controller] text in Task{do{try await controller?.text(text)}catch{controller?.present(error)}} }
        view.sendKey={ [weak controller] key,mods in Task{do{try await controller?.key(key,modifiers:mods)}catch{controller?.present(error)}} }
        if sessionChanged { view.resetSessionGeometry() }
    }
}

final class NativeTerminalView:UIView,UITextViewDelegate {
    var frameValue:TerminalFrame?
    var inputAllowed=false{didSet{input.isEditable=inputAllowed;if !inputAllowed{input.resignFirstResponder()}}}
    var fontSize:CGFloat=14{didSet{if oldValue != fontSize{cachedMetrics=nil;lastLayout = .zero;setNeedsLayout()}}}
    var sessionID: UUID?
    var sendText:((String)->Void)?,sendKey:((UInt32,UInt32)->Void)?
    var onResize:((Int,Int,Int,Int)->Void)?
    var onHistoryScroll: ((Int) -> Void)?
    private var historyTranslation: CGFloat = 0
    private var lastLayout:CGSize = .zero
    private var cachedMetrics: (regular: UIFont, bold: UIFont, cell: CGSize)?
    private let input=TerminalInputTextView()
    private var selectionStart:CGPoint?,selectionEnd:CGPoint?
    override init(frame:CGRect){super.init(frame:frame);backgroundColor=UIColor(rgb:0x080c10);isAccessibilityElement=true;accessibilityLabel="远程终端";clipsToBounds=true
        input.delegate=self;input.text="\u{200B}";input.backgroundColor = .clear;input.textColor = .clear;input.tintColor = .clear;input.autocorrectionType = .no;input.spellCheckingType = .no;input.smartDashesType = .no;input.smartQuotesType = .no;input.autocapitalizationType = .none;input.returnKeyType = .default;input.isScrollEnabled=false
        input.onDelete={ [weak self] in self?.sendKey?(3,0) };input.onInterrupt={ [weak self] in self?.sendText?("\u{3}") };input.onKey={ [weak self] key,mods in self?.sendKey?(key,mods) };addSubview(input)
        addGestureRecognizer(UITapGestureRecognizer(target:self,action:#selector(focus)))
        let long=UILongPressGestureRecognizer(target:self,action:#selector(selectText(_:)));addGestureRecognizer(long)
        let historyPan=UIPanGestureRecognizer(target:self,action:#selector(scrollHistory(_:)))
        historyPan.minimumNumberOfTouches=2;historyPan.maximumNumberOfTouches=2;addGestureRecognizer(historyPan)
        accessibilityHint="双指上下滑动浏览历史，长按可复制。"
        addInteraction(UIContextMenuInteraction(delegate:self))
        NotificationCenter.default.addObserver(self,selector:#selector(showKeyboard(_:)),name:.terminalShowKeyboard,object:nil)
    }
    required init?(coder:NSCoder){fatalError("init(coder:) has not been implemented")}
    deinit { NotificationCenter.default.removeObserver(self) }
    func resetSessionGeometry() { selectionStart = nil; selectionEnd = nil; historyTranslation = 0; lastLayout = .zero; setNeedsLayout() }
    override func layoutSubviews(){super.layoutSubviews();let point=cursorPoint;input.frame=CGRect(x:point.x,y:point.y,width:max(30,bounds.width-point.x),height:32)
        if bounds.size != lastLayout{lastLayout=bounds.size;if bounds.width>0,bounds.height>0{onResize?(Int(bounds.width/cell.width),Int(bounds.height/cell.height),Int(ceil(cell.width*contentScaleFactor)),Int(ceil(cell.height*contentScaleFactor)))}}
    }
    private func metrics() -> (regular: UIFont, bold: UIFont, cell: CGSize) {
        if let cachedMetrics { return cachedMetrics }
        let regular = UIFont.monospacedSystemFont(ofSize: fontSize, weight: .regular)
        let bold = UIFont.monospacedSystemFont(ofSize: fontSize, weight: .bold)
        let w = ("M" as NSString).size(withAttributes: [.font: regular]).width
        let result = (regular, bold, CGSize(width: w, height: ceil(regular.lineHeight)))
        cachedMetrics = result
        return result
    }
    private var cell:CGSize{metrics().cell}
    private var cursorPoint:CGPoint{guard let f=frameValue else{return .zero};return .init(x:CGFloat(f.cursorColumn)*cell.width*(f.lineRenditions[f.cursorRow]==0 ? 1:2),y:CGFloat(f.cursorRow)*cell.height)}
    override func draw(_ rect:CGRect){guard let f=frameValue,let context=UIGraphicsGetCurrentContext() else{return}
        let m = metrics(), size = m.cell
        var colorCache: [UInt32: UIColor] = [:]
        func cachedColor(_ rgb: UInt32) -> UIColor {
            if let existing = colorCache[rgb] { return existing }
            let created = UIColor(rgb: rgb); colorCache[rgb] = created; return created
        }
        let selectionRange: ClosedRange<Int>? = {
            guard let a = selectionStart, let b = selectionEnd else { return nil }
            let first = max(0, min(f.rows - 1, Int(min(a.y, b.y) / size.height)))
            let last = max(0, min(f.rows - 1, Int(max(a.y, b.y) / size.height)))
            return first...last
        }()
        for row in 0..<f.rows {
            let rowY = CGFloat(row) * size.height
            if rowY + size.height < rect.minY || rowY > rect.maxY { continue }
            let rendition=f.lineRenditions[row],scaled=rendition != 0
            let colLimit = scaled ? max(1, f.columns / 2) : f.columns
            let rowBase = row * f.columns
            context.saveGState();context.clip(to:CGRect(x:0,y:rowY,width:bounds.width,height:size.height))
            context.translateBy(x:0,y:rowY-(rendition==3 ? size.height:0));context.scaleBy(x:scaled ? 2:1,y:rendition>=2 ? 2:1)
            // Batch contiguous background spans per row to cut CoreGraphics fill calls.
            var col = 0
            while col < colLimit {
                let bg = f.cells[rowBase + col].background
                var end = col + 1
                while end < colLimit && f.cells[rowBase + end].background == bg { end += 1 }
                context.setFillColor(cachedColor(bg).cgColor)
                context.fill(CGRect(x: CGFloat(col) * size.width, y: 0, width: CGFloat(end - col) * size.width, height: size.height))
                col = end
            }
            // Batch contiguous ASCII single-width runs sharing style; wide/complex cells draw at exact column.
            col = 0
            while col < colLimit {
                let c = f.cells[rowBase + col]
                if c.continuation || c.flags & 32 != 0 || c.text.isEmpty || c.text == " " { col += 1; continue }
                let bold = c.flags & 1 != 0, underline = c.flags & 16 != 0
                let isSimpleAscii = c.text.utf8.count == 1 && (col + 1 >= colLimit || !f.cells[rowBase + col + 1].continuation)
                var attributes: [NSAttributedString.Key: Any] = [.font: bold ? m.bold : m.regular, .foregroundColor: cachedColor(c.foreground)]
                if underline { attributes[.underlineStyle] = NSUnderlineStyle.single.rawValue }
                if isSimpleAscii {
                    var run = c.text
                    var next = col + 1
                    while next < colLimit {
                        let nc = f.cells[rowBase + next]
                        guard !nc.continuation, nc.flags & 32 == 0, nc.foreground == c.foreground,
                              (nc.flags & 1 != 0) == bold, (nc.flags & 16 != 0) == underline,
                              nc.text.utf8.count == 1,
                              (next + 1 >= colLimit || !f.cells[rowBase + next + 1].continuation) else { break }
                        run.append(nc.text); next += 1
                    }
                    (run as NSString).draw(at: CGPoint(x: CGFloat(col) * size.width, y: 0), withAttributes: attributes)
                    col = next
                } else {
                    (c.text as NSString).draw(at: CGPoint(x: CGFloat(col) * size.width, y: 0), withAttributes: attributes)
                    col += 1
                }
            }
            context.restoreGState()
            if let selectionRange, selectionRange.contains(row) {
                context.setFillColor(UIColor.systemBlue.withAlphaComponent(0.28).cgColor)
                context.fill(CGRect(x: 0, y: rowY, width: bounds.width, height: size.height))
            }
        }
        if f.cursorVisible{context.setFillColor(UIColor.white.withAlphaComponent(0.45).cgColor);context.fill(CGRect(origin:cursorPoint,size:size))}
        if UIAccessibility.isVoiceOverRunning {
            accessibilityValue=f.cells.enumerated().map{$0.offset%f.columns==f.columns-1 ? $0.element.text+"\n":$0.element.text}.joined()
        }
    }
    @objc private func focus(){if selectionStart != nil{selectionStart=nil;selectionEnd=nil;setNeedsDisplay()};if inputAllowed{input.becomeFirstResponder()}}
    @objc private func scrollHistory(_ gesture: UIPanGestureRecognizer) {
        if gesture.state == .began { historyTranslation = 0 }
        let translation = gesture.translation(in: self).y
        let rows = Int((translation - historyTranslation) / cell.height)
        if rows != 0 { historyTranslation += CGFloat(rows) * cell.height; onHistoryScroll?(rows) }
    }
    @objc private func showKeyboard(_ notification:Notification){if notification.object as? UUID == sessionID { focus() }}
    func textViewDidChange(_ textView:UITextView){guard inputAllowed,textView.markedTextRange==nil else{return};let text=textView.text.replacingOccurrences(of:"\u{200B}",with:"");if !text.isEmpty{sendText?(text)};textView.text="\u{200B}"}
    @objc private func selectText(_ gesture:UILongPressGestureRecognizer){if gesture.state == .began{selectionStart=gesture.location(in:self)};selectionEnd=gesture.location(in:self);setNeedsDisplay();if gesture.state == .ended{UIAccessibility.post(notification:.announcement,argument:"长按菜单可复制所选终端文本。")}}
    private var selectedText:String{guard let f=frameValue else{return ""};guard let a=selectionStart,let b=selectionEnd else{return f.cells.enumerated().map{$0.offset%f.columns==f.columns-1 ? $0.element.text+"\n":$0.element.text}.joined()};let first=max(0,min(f.rows-1,Int(min(a.y,b.y)/cell.height))),last=max(0,min(f.rows-1,Int(max(a.y,b.y)/cell.height)));return (first...last).map{row in f.cells[(row*f.columns)..<((row+1)*f.columns)].filter{!$0.continuation}.map(\.text).joined()}.joined(separator:"\n")}
    fileprivate func copySelection(){UIPasteboard.general.string=selectedText}
}
extension NativeTerminalView:UIContextMenuInteractionDelegate{
    func contextMenuInteraction(_ interaction:UIContextMenuInteraction,configurationForMenuAtLocation location:CGPoint)->UIContextMenuConfiguration?{
        .init(identifier:nil,previewProvider:nil){[weak self] _ in UIMenu(children:[UIAction(title:"复制",image:UIImage(systemName:"doc.on.doc")){_ in self?.copySelection()}])}
    }
}
final class TerminalInputTextView:UITextView {
    var onDelete:(()->Void)?,onInterrupt:(()->Void)?,onKey:((UInt32,UInt32)->Void)?
    override func deleteBackward(){if markedTextRange != nil{super.deleteBackward()}else{onDelete?()}}
    override var keyCommands:[UIKeyCommand]?{[
        UIKeyCommand(input:UIKeyCommand.inputUpArrow,modifierFlags:[],action:#selector(up)),UIKeyCommand(input:UIKeyCommand.inputDownArrow,modifierFlags:[],action:#selector(down)),
        UIKeyCommand(input:UIKeyCommand.inputLeftArrow,modifierFlags:[],action:#selector(left)),UIKeyCommand(input:UIKeyCommand.inputRightArrow,modifierFlags:[],action:#selector(right)),
        UIKeyCommand(input:UIKeyCommand.inputEscape,modifierFlags:[],action:#selector(escape)),UIKeyCommand(input:"c",modifierFlags:.control,action:#selector(interrupt))]}
    @objc private func up(){onKey?(12,0)};@objc private func down(){onKey?(13,0)};@objc private func left(){onKey?(14,0)};@objc private func right(){onKey?(15,0)};@objc private func escape(){onKey?(5,0)};@objc private func interrupt(){onInterrupt?()}
}
