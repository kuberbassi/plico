import {Node, createBlockMarkdownSpec, mergeAttributes} from "@tiptap/core";
import {NodeViewWrapper, NodeViewContent, ReactNodeViewRenderer, type NodeViewProps} from "@tiptap/react";
import {Info, Lightbulb, Warning, PushPin, MinusCircle, X} from "@phosphor-icons/react";
import {detectCalloutKind} from "./liveMarkdown";

export const calloutKinds = [
  {id:"info",label:"Information",icon:Info},
  {id:"tip",label:"Tip",icon:Lightbulb},
  {id:"warning",label:"Warning",icon:Warning},
  {id:"important",label:"Important",icon:PushPin},
  {id:"none",label:"No icon",icon:MinusCircle},
];

function CalloutView({node,updateAttributes,editor,getPos}:NodeViewProps) {
  const kind = calloutKinds.find(item=>item.id===node.attrs.kind)??calloutKinds[0];
  const Icon = kind.icon;
  const unwrap = (event: React.MouseEvent) => {
    event.preventDefault();
    event.stopPropagation();
    const pos = typeof getPos === "function" ? getPos() : undefined;
    if (typeof pos === "number") {
      const tr = editor.state.tr.replaceWith(pos, pos + node.nodeSize, node.content);
      editor.view.dispatch(tr);
      editor.commands.focus();
    }
  };
  return <NodeViewWrapper className="callout" data-type="callout" data-kind={kind.id}>
    <button className="callout-icon" contentEditable={false} title={kind.label+" · Change callout style"} aria-label="Change callout style"
      onClick={()=>updateAttributes({kind:calloutKinds[(calloutKinds.indexOf(kind)+1)%calloutKinds.length].id})}><Icon size={23} weight="duotone"/></button>
    <NodeViewContent className="callout-content"/>
    <button className="callout-remove" type="button" contentEditable={false} title="Remove callout (keep text)" aria-label="Remove callout" onClick={unwrap}><X size={14}/></button>
  </NodeViewWrapper>;
}

export const Callout = Node.create({
  name:"callout",
  group:"block",
  content:"block+",
  defining:true,
  addAttributes(){return {kind:{default:"info",parseHTML:element=>element.getAttribute("data-kind")||detectCalloutKind(element.textContent||""),renderHTML:attrs=>({"data-kind":attrs.kind})}};},
  parseHTML(){return [{tag:'div[data-type="callout"]'},{tag:"aside"}];},
  renderHTML({HTMLAttributes}){return ["div",mergeAttributes(HTMLAttributes,{"data-type":"callout",class:"callout"}),0];},
  addKeyboardShortcuts(){
    return {
      Backspace: ({editor}) => {
        const {$from, empty} = editor.state.selection;
        if (!empty || $from.parentOffset !== 0 || !editor.isActive("callout")) return false;
        // Only lift when cursor is at the start of the first block inside the callout.
        if ($from.depth >= 2 && $from.index($from.depth - 1) === 0 && $from.node(-1).type.name === "callout") {
          return editor.commands.lift("callout");
        }
        return false;
      },
    };
  },
  addNodeView(){return ReactNodeViewRenderer(CalloutView);},
  ...createBlockMarkdownSpec({nodeName:"callout",content:"block",defaultAttributes:{kind:"info"},allowedAttributes:["kind"]}),
});
