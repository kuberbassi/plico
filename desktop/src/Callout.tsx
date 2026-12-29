import {Node, createBlockMarkdownSpec, mergeAttributes} from "@tiptap/core";
import {NodeViewWrapper, NodeViewContent, ReactNodeViewRenderer, type NodeViewProps} from "@tiptap/react";
import {Info, Lightbulb, Warning, PushPin, MinusCircle} from "@phosphor-icons/react";

import {detectCalloutKind} from "./liveMarkdown";

export const calloutKinds = [
  {id:"info",label:"Information",icon:Info},
  {id:"tip",label:"Tip",icon:Lightbulb},
  {id:"warning",label:"Warning",icon:Warning},
  {id:"important",label:"Important",icon:PushPin},
  {id:"none",label:"No icon",icon:MinusCircle},
];

function CalloutView({node,updateAttributes}:NodeViewProps) {
  const kind = calloutKinds.find(item=>item.id===node.attrs.kind)??calloutKinds[0];
  const Icon = kind.icon;
  return <NodeViewWrapper className="callout" data-type="callout" data-kind={kind.id}>
    <button className="callout-icon" contentEditable={false} title={kind.label+" · Change callout style"} aria-label="Change callout style"
      onClick={()=>updateAttributes({kind:calloutKinds[(calloutKinds.indexOf(kind)+1)%calloutKinds.length].id})}><Icon size={23} weight="duotone"/></button>
    <NodeViewContent className="callout-content"/>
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
  addNodeView(){return ReactNodeViewRenderer(CalloutView);},
  ...createBlockMarkdownSpec({nodeName:"callout",content:"block",defaultAttributes:{kind:"info"},allowedAttributes:["kind"]}),
});
