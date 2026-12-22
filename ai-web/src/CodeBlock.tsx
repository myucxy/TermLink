import {t} from './i18n';
import {memo,useEffect,useState} from 'react';

export const CodeBlock = memo(function CodeBlock({value,language,onCopy,onPreview}:{value:string;language:string;onCopy:()=>void;onPreview:()=>void}) {
  const [highlighted,setHighlighted]=useState<{source:string;language:string;markup:string}>({source:'',language:'',markup:''});
  useEffect(()=>{
    let active=true;
    if(!language||value.length>24000){
      setHighlighted({source:value,language,markup:''});
      return;
    }
    // Defer highlighting while tokens arrive, keeping previous highlight visible to prevent flicker.
    const timer=setTimeout(()=>{
      void import('./highlight').then(({highlight})=>{
        if(active)setHighlighted({source:value,language,markup:highlight(value,language)});
      }).catch(()=>{});
    },250);
    return()=>{active=false;clearTimeout(timer);};
  },[value,language]);
  const showMarkup = highlighted.markup && highlighted.source === value && highlighted.language === language;
  return <div className="code"><div className="code-head"><span>{language||t('代码')}</span><button onClick={onCopy}>{t('复制')}</button>{language==='html'&&<button onClick={onPreview}>{t('预览')}</button>}</div>
    <pre>{showMarkup?<code dangerouslySetInnerHTML={{__html:highlighted.markup}}/>:<code>{value}</code>}</pre></div>;
});
