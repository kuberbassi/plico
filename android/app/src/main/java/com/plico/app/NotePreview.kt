package com.plico.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private data class PreviewLine(val text:String,val type:String,val checked:Boolean=false,val level:Int=0,val prefix:String="",val site:String?=null)
private val previewTask=Regex("^[-*+]\\s+\\[([ xX])]\\s*(.*)$")
private val previewHeading=Regex("^(#{1,6})\\s+(.+)$")
private val previewBullet=Regex("^[-*+]\\s+(.+)$")
private val previewOrdered=Regex("^(\\d+[.)])\\s+(.+)$")
private val previewEmbed=Regex("^:::embed\\s+\\{([^}]*)\\}\\s*:::$")
private val inlineMark=Regex("(\\*\\*[^*]+\\*\\*|__[^_]+__|~~[^~]+~~|==[^=]+==|`[^`]+`|\\*[^*]+\\*|_[^_]+_)")
private val mdLinkUrl=Regex("\\[[^]]+]\\(((?:https?://|attachment:)[^)]+)\\)")
private val bareHttpUrl=Regex("https?://[^\\s)]+")

private fun detectSite(raw:String):String? {
    if(raw.startsWith("attachment:"))return "attachment"
    val host=runCatching{android.net.Uri.parse(raw).host?.removePrefix("www.")?.lowercase().orEmpty()}.getOrDefault("")
    return when {
        host.isBlank()->null
        host=="youtu.be"||host.endsWith("youtube.com")->"youtube"
        host=="github.com"||host.endsWith(".github.com")||host.endsWith(".github.io")->"github"
        host.endsWith("notion.so")||host.endsWith("notion.site")->"notion"
        host.endsWith("google.com")||host=="goo.gl"||host.endsWith("withgoogle.com")->"google"
        host.endsWith("udemy.com")->"udemy"
        host.endsWith("reddit.com")||host=="redd.it"->"reddit"
        host=="x.com"||host.endsWith("twitter.com")->"x"
        host.endsWith("discord.com")||host=="discord.gg"->"discord"
        host.endsWith("figma.com")->"figma"
        host.endsWith("spotify.com")->"spotify"
        else->"web"
    }
}

private fun firstSite(text:String):String? {
    mdLinkUrl.find(text)?.groupValues?.get(1)?.let{return detectSite(it)}
    bareHttpUrl.find(text)?.value?.let{return detectSite(it)}
    return null
}

@Composable
private fun PreviewSiteBadge(site:String,modifier:Modifier=Modifier.size(13.dp)) {
    when(site){
        "youtube"->Canvas(modifier){
            drawRoundRect(Color(0xFFFF0033),topLeft=Offset(0f,size.height*0.18f),size=Size(size.width,size.height*0.64f),cornerRadius=CornerRadius(size.width*0.22f,size.width*0.22f))
            val tri=Path().apply{
                moveTo(size.width*0.41f,size.height*0.33f)
                lineTo(size.width*0.67f,size.height*0.5f)
                lineTo(size.width*0.41f,size.height*0.67f)
                close()
            }
            drawPath(tri,Color.White)
        }
        "reddit"->Canvas(modifier){
            drawCircle(Color(0xFFFF4500))
            drawCircle(Color.White,radius=size.minDimension*0.11f,center=Offset(size.width*0.36f,size.height*0.48f))
            drawCircle(Color.White,radius=size.minDimension*0.11f,center=Offset(size.width*0.64f,size.height*0.48f))
        }
        "spotify"->Canvas(modifier){
            drawCircle(Color(0xFF1DB954))
            drawLine(Color.Black,Offset(size.width*0.26f,size.height*0.42f),Offset(size.width*0.74f,size.height*0.42f),strokeWidth=size.minDimension*0.09f)
            drawLine(Color.Black,Offset(size.width*0.30f,size.height*0.60f),Offset(size.width*0.70f,size.height*0.60f),strokeWidth=size.minDimension*0.09f)
        }
        "discord"->Canvas(modifier){drawRoundRect(Color(0xFF5865F2),cornerRadius=CornerRadius(size.width*0.28f,size.width*0.28f))}
        "udemy"->Canvas(modifier){drawRoundRect(Color(0xFFA435F0),cornerRadius=CornerRadius(size.width*0.24f,size.width*0.24f))}
        "figma"->Canvas(modifier){drawCircle(Color(0xFFF24E1E))}
        "google"->Canvas(modifier){drawCircle(Color(0xFF4285F4))}
        "notion"->Canvas(modifier){
            drawRoundRect(Color.White,cornerRadius=CornerRadius(size.width*0.2f,size.width*0.2f))
            drawRoundRect(Color(0xFF222222),style=Stroke(width=size.minDimension*0.1f),cornerRadius=CornerRadius(size.width*0.2f,size.width*0.2f))
        }
        "github"->PhIcon(R.drawable.ph_github_logo,modifier=modifier,tint=MaterialTheme.colorScheme.onSurface)
        "attachment"->PhIcon(R.drawable.ph_paperclip,modifier=modifier,tint=MaterialTheme.colorScheme.primary)
        "x"->PhIcon(R.drawable.ph_x,modifier=modifier,tint=MaterialTheme.colorScheme.onSurface)
        else->PhIcon(R.drawable.ph_link_simple,modifier=modifier,tint=MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun shortUrlPreview(raw:String):String = runCatching {
    val uri=android.net.Uri.parse(raw)
    val host=(uri.host?:"").removePrefix("www.").lowercase()
    val segs=uri.pathSegments.orEmpty().filter{it.isNotBlank()}
    when {
        host=="youtu.be"&&segs.isNotEmpty()->"YouTube · ${segs[0]}"
        host.endsWith("youtube.com")->{
            val v=uri.getQueryParameter("v")
            val list=uri.getQueryParameter("list")
            when {
                !v.isNullOrBlank()&&!list.isNullOrBlank()->"YouTube · $v (playlist)"
                !v.isNullOrBlank()->"YouTube · $v"
                !list.isNullOrBlank()->"YouTube playlist"
                else->"YouTube"
            }
        }
        host=="github.com"&&segs.size>=2->"${segs[0]}/${segs[1]}"
        host.isNotBlank()->{
            val slug=segs.lastOrNull{it.length>3&&it.any(Char::isLetter)}
                ?.replace(Regex("[-_]+")," ")?.trim()
                ?.replaceFirstChar{it.uppercase()}
            if(!slug.isNullOrBlank())"${slug.take(36)} · $host" else host
        }
        else->raw
    }
}.getOrDefault(raw)

private fun parsePreview(markdown:String, maxLines:Int=4):List<PreviewLine> = buildList {
    var fenced=false
    for(raw in markdown.take(if(maxLines>4)8000 else 2400).lineSequence()){
        val line=raw.trim()
        val embed=previewEmbed.matchEntire(line)
        if(embed!=null){
            val attrs=embed.groupValues[1]
            val title=Regex("\\btitle=\"([^\"]+)\"").find(attrs)?.groupValues?.get(1)
            val url=Regex("\\burl=\"([^\"]+)\"").find(attrs)?.groupValues?.get(1)
            add(PreviewLine(title?.takeIf{it.isNotBlank()}?:url?.let(::shortUrlPreview)?:"Embedded link","embed",site=url?.let(::detectSite)?:"web"))
            if(size>=maxLines)break
            continue
        }
        if(line.isBlank()||line.startsWith(":::")||line.matches(Regex("(?i)</?aside\\b[^>]*>"))||line.matches(Regex("[-*_]{3,}")))continue
        if(line.startsWith("\u0060\u0060\u0060")||line.startsWith("~~~")){fenced=!fenced;continue}
        val task=previewTask.matchEntire(line)
        val heading=previewHeading.matchEntire(line)
        val bullet=previewBullet.matchEntire(line)
        val ordered=previewOrdered.matchEntire(line)
        val next=when {
            fenced->PreviewLine(line,"code")
            task!=null->PreviewLine(task.groupValues[2],"task",task.groupValues[1].equals("x",true),site=firstSite(task.groupValues[2]))
            heading!=null->PreviewLine(heading.groupValues[2],"heading",level=heading.groupValues[1].length.coerceAtMost(3),site=firstSite(heading.groupValues[2]))
            bullet!=null->PreviewLine(bullet.groupValues[1],"bullet",site=firstSite(bullet.groupValues[1]))
            ordered!=null->PreviewLine(ordered.groupValues[2],"ordered",prefix=ordered.groupValues[1],site=firstSite(ordered.groupValues[2]))
            line.startsWith(">")->line.removePrefix(">").trim().let{PreviewLine(it,"quote",site=firstSite(it))}
            else->line.trim('|').replace(Regex("\\s*\\|\\s*"),"  |  ").let{PreviewLine(it,"text",site=firstSite(it))}
        }
        add(next)
        if(size>=maxLines)break
    }
}

private fun formatInlineMarkdown(raw:String, codeBg:androidx.compose.ui.graphics.Color?=null):AnnotatedString {
    val plain=raw
        .replace("&amp;","&")
        .replace(Regex("(?i)</?(?:span|mark|aside|div|u|sub|sup)\\b[^>]*>"),"")
        .replace(Regex("\\\\([_*~`\\[\\]()#+\\-])"),"$1")
        .replace(Regex("!\\[([^]]*)]\\([^)]*\\)")){it.groupValues[1].ifBlank{"Image"}}
        .replace(Regex("\\[([^]]+)]\\([^)]*\\)"),"$1")
        .replace(Regex("https?://[^\\s)]+")){shortUrlPreview(it.value)}
    return buildAnnotatedString{
        var cursor=0
        inlineMark.findAll(plain).forEach{match->
            append(plain.substring(cursor,match.range.first))
            val token=match.value
            when{
                token.startsWith("**")||token.startsWith("__")->withStyle(SpanStyle(fontWeight=FontWeight.SemiBold)){append(token.substring(2,token.length-2))}
                token.startsWith("~~")->withStyle(SpanStyle(textDecoration=TextDecoration.LineThrough)){append(token.substring(2,token.length-2))}
                token.startsWith("==")->append(token.substring(2,token.length-2))
                token.startsWith("`")->withStyle(SpanStyle(fontFamily=FontFamily.Monospace,background=codeBg?:androidx.compose.ui.graphics.Color.Transparent)){append(token.substring(1,token.length-1))}
                else->withStyle(SpanStyle(fontStyle=FontStyle.Italic)){append(token.substring(1,token.length-1))}
            }
            cursor=match.range.last+1
        }
        append(plain.substring(cursor))
    }
}

@Composable
internal fun NotePreview(markdown:String,modifier:Modifier=Modifier){
    val lines=remember(markdown){parsePreview(markdown,3)}
    val colors=MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(3.dp)){
        if(lines.isEmpty())Text("Empty note",style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
        lines.forEach{line->
            val text=remember(line){formatInlineMarkdown(line.text)}
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(5.dp)){
                if(line.type=="task")PhIcon(if(line.checked)R.drawable.ph_check_square else R.drawable.ph_square,modifier=Modifier.size(14.dp),tint=colors.primary)
                if((line.type=="bullet"||line.type=="ordered")&&line.site==null)Text(if(line.type=="bullet")"\u2022" else line.prefix,style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                if(line.site!=null)PreviewSiteBadge(line.site,Modifier.size(13.dp))
                Text(text,Modifier.weight(1f),style=MaterialTheme.typography.bodySmall,
                    color=if(line.type=="heading"||line.type=="embed")colors.onSurface else colors.onSurfaceVariant,
                    fontWeight=if(line.type=="heading"||line.type=="embed")FontWeight.SemiBold else null,
                    textDecoration=if(line.checked)TextDecoration.LineThrough else null,
                    maxLines=1,overflow=TextOverflow.Ellipsis)
            }
        }
    }
}

/**
 * Full-page formatted Compose preview shown during the shared-bounds morph so notes
 * look properly formatted from Frame 0 while the warm WebView finishes swapping.
 */
@Composable
internal fun FullNotePreview(markdown:String,modifier:Modifier=Modifier){
    val lines=remember(markdown){parsePreview(markdown,24)}
    val colors=MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(6.dp)){
        if(lines.isEmpty()){
            Text("Write something, or type / for blocks…",fontFamily=PlicoBodyFont,fontSize=16.sp,color=colors.onSurfaceVariant.copy(alpha=.6f))
            return@Column
        }
        lines.forEach{line->
            val styled=remember(line,colors.surfaceVariant){formatInlineMarkdown(line.text,colors.surfaceVariant)}
            when(line.type){
                "heading"->{
                    val size=when(line.level){1->29.sp;2->23.sp;else->19.sp}
                    Text(styled,fontFamily=PlicoDisplayFont,fontSize=size,fontWeight=FontWeight.SemiBold,lineHeight=(size.value*1.25f).sp,color=colors.onSurface,modifier=Modifier.padding(top=if(line.level==1)8.dp else 4.dp))
                }
                "bullet","ordered"->Row(Modifier.fillMaxWidth().padding(start=10.dp),verticalAlignment=Alignment.Top,horizontalArrangement=Arrangement.spacedBy(10.dp)){
                    Text(if(line.type=="bullet")"\u2022" else line.prefix,fontFamily=PlicoBodyFont,fontSize=16.sp,color=colors.onSurface)
                    Text(styled,Modifier.weight(1f),fontFamily=PlicoBodyFont,fontSize=16.sp,lineHeight=26.sp,color=colors.onSurface)
                }
                "task"->Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.Top,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    PhIcon(if(line.checked)R.drawable.ph_check_square else R.drawable.ph_square,modifier=Modifier.padding(top=3.dp).size(20.dp),tint=if(line.checked)colors.primary else colors.onSurfaceVariant)
                    Text(styled,Modifier.weight(1f),fontFamily=PlicoBodyFont,fontSize=16.sp,lineHeight=26.sp,color=if(line.checked)colors.onSurfaceVariant else colors.onSurface,textDecoration=if(line.checked)TextDecoration.LineThrough else null)
                }
                "quote"->Row(Modifier.fillMaxWidth().padding(vertical=4.dp),verticalAlignment=Alignment.CenterVertically){
                    Box(Modifier.width(3.dp).height(22.dp).clip(RoundedCornerShape(2.dp)).background(colors.primary))
                    Text(styled,Modifier.padding(start=12.dp),fontFamily=PlicoBodyFont,fontSize=16.sp,lineHeight=26.sp,color=colors.onSurfaceVariant)
                }
                "code"->Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(colors.surfaceVariant.copy(alpha=.5f)).padding(horizontal=12.dp,vertical=6.dp)){
                    Text(line.text,fontFamily=FontFamily.Monospace,fontSize=14.sp,color=colors.onSurface)
                }
                else->Text(styled,fontFamily=PlicoBodyFont,fontSize=16.sp,lineHeight=26.sp,color=colors.onSurface)
            }
        }
    }
}
