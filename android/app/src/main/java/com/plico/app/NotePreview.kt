package com.plico.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
private sealed class PreviewBlock {
    data class Line(val line:PreviewLine):PreviewBlock()
    data class Table(val headers:List<String>,val rows:List<List<String>>):PreviewBlock()
}
private val previewTask=Regex("^[-*+]\\s+\\[([ xX])]\\s*(.*)$")
private val previewHeading=Regex("^(#{1,6})\\s+(.+)$")
private val previewBullet=Regex("^[-*+]\\s+(.+)$")
private val previewOrdered=Regex("^(\\d+[.)])\\s+(.+)$")
private val previewEmbed=Regex("^:::embed\\s+\\{([^}]*)\\}\\s*:::$")
private val tableSepCell=Regex("^:?-{2,}:?$")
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
        "discord"->Canvas(modifier){
            drawRoundRect(Color(0xFF5865F2),topLeft=Offset(0f,size.height*0.14f),size=Size(size.width,size.height*0.72f),cornerRadius=CornerRadius(size.width*0.32f,size.width*0.32f))
            drawCircle(Color.White,radius=size.minDimension*0.12f,center=Offset(size.width*0.35f,size.height*0.50f))
            drawCircle(Color.White,radius=size.minDimension*0.12f,center=Offset(size.width*0.65f,size.height*0.50f))
        }
        "udemy"->Canvas(modifier){
            drawRoundRect(Color(0xFFA435F0),cornerRadius=CornerRadius(size.width*0.24f,size.width*0.24f))
            val stroke=Stroke(width=size.minDimension*0.13f,cap=androidx.compose.ui.graphics.StrokeCap.Round,join=androidx.compose.ui.graphics.StrokeJoin.Round)
            val caret=Path().apply{
                moveTo(size.width*0.28f,size.height*0.36f)
                lineTo(size.width*0.50f,size.height*0.22f)
                lineTo(size.width*0.72f,size.height*0.36f)
            }
            val u=Path().apply{
                moveTo(size.width*0.30f,size.height*0.48f)
                lineTo(size.width*0.30f,size.height*0.64f)
                quadraticTo(size.width*0.50f,size.height*0.84f,size.width*0.70f,size.height*0.64f)
                lineTo(size.width*0.70f,size.height*0.48f)
            }
            drawPath(caret,Color.White,style=stroke)
            drawPath(u,Color.White,style=stroke)
        }
        "figma"->Canvas(modifier){
            val r=size.minDimension*0.17f
            drawCircle(Color(0xFFF24E1E),radius=r,center=Offset(size.width*0.35f,size.height*0.22f))
            drawCircle(Color(0xFFFF7262),radius=r,center=Offset(size.width*0.65f,size.height*0.22f))
            drawCircle(Color(0xFFA259FF),radius=r,center=Offset(size.width*0.35f,size.height*0.50f))
            drawCircle(Color(0xFF1ABCFE),radius=r,center=Offset(size.width*0.65f,size.height*0.50f))
            drawCircle(Color(0xFF0ACF83),radius=r,center=Offset(size.width*0.35f,size.height*0.78f))
        }
        "google"->Canvas(modifier){
            val sw=size.minDimension*0.20f
            val inset=sw/2f
            val arcSize=Size(size.width-sw,size.height-sw)
            val tl=Offset(inset,inset)
            drawArc(Color(0xFF4285F4),startAngle=-15f,sweepAngle=65f,useCenter=false,topLeft=tl,size=arcSize,style=Stroke(sw))
            drawArc(Color(0xFF34A853),startAngle=50f,sweepAngle=110f,useCenter=false,topLeft=tl,size=arcSize,style=Stroke(sw))
            drawArc(Color(0xFFFBBC05),startAngle=160f,sweepAngle=60f,useCenter=false,topLeft=tl,size=arcSize,style=Stroke(sw))
            drawArc(Color(0xFFEA4335),startAngle=220f,sweepAngle=105f,useCenter=false,topLeft=tl,size=arcSize,style=Stroke(sw))
            drawLine(Color(0xFF4285F4),Offset(size.width*0.50f,size.height*0.50f),Offset(size.width*0.92f,size.height*0.50f),strokeWidth=sw)
        }
        "notion"->Canvas(modifier){
            drawRoundRect(Color.White,cornerRadius=CornerRadius(size.width*0.2f,size.width*0.2f))
            drawRoundRect(Color(0xFF222222),style=Stroke(width=size.minDimension*0.09f),cornerRadius=CornerRadius(size.width*0.2f,size.width*0.2f))
            val nPath=Path().apply{
                moveTo(size.width*0.32f,size.height*0.74f)
                lineTo(size.width*0.32f,size.height*0.26f)
                lineTo(size.width*0.68f,size.height*0.74f)
                lineTo(size.width*0.68f,size.height*0.26f)
            }
            drawPath(nPath,Color(0xFF111111),style=Stroke(width=size.minDimension*0.13f,cap=androidx.compose.ui.graphics.StrokeCap.Round,join=androidx.compose.ui.graphics.StrokeJoin.Round))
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

private fun splitTableRow(line:String):List<String> =
    line.trim().removePrefix("|").removeSuffix("|").split("|").map{it.trim()}

private fun isTableSeparator(line:String):Boolean {
    val t=line.trim()
    if(!t.contains('-'))return false
    val cells=splitTableRow(t)
    return cells.size>=2&&cells.all{tableSepCell.matches(it)}
}

private fun parsePreviewBlocks(markdown:String, maxLines:Int=4, maxTableRows:Int=3):List<PreviewBlock> = buildList {
    val rawLines=markdown.take(if(maxLines>4)8000 else 3000).replace("\r\n","\n").split("\n")
    var fenced=false
    var count=0
    var i=0
    while(i<rawLines.size&&count<maxLines){
        val line=rawLines[i].trim()
        val embed=previewEmbed.matchEntire(line)
        if(embed!=null){
            val attrs=embed.groupValues[1]
            val title=Regex("\\btitle=\"([^\"]+)\"").find(attrs)?.groupValues?.get(1)
            val url=Regex("\\burl=\"([^\"]+)\"").find(attrs)?.groupValues?.get(1)
            add(PreviewBlock.Line(PreviewLine(title?.takeIf{it.isNotBlank()}?:url?.let(::shortUrlPreview)?:"Embedded link","embed",site=url?.let(::detectSite)?:"web")))
            count++
            i++
            continue
        }
        if(line.isBlank()||line.matches(Regex("(?i)</?aside\\b[^>]*>"))||line.matches(Regex("[-*_]{3,}"))){i++;continue}
        if(line.startsWith(":::")){
            // Surface single-line `:::info Text :::` content cleanly without leaking raw `:::` markers.
            val singleLine=Regex("(?i)^:::(?:info|information|tip|hint|warning|warn|caution|danger|alert|important|note|callout|none|plain)\\s+(.+?)\\s*:::$").matchEntire(line)
            if(singleLine!=null){
                add(PreviewBlock.Line(PreviewLine(singleLine.groupValues[1].trim(),"quote",site=firstSite(singleLine.groupValues[1]))))
                count++
            }
            i++
            continue
        }
        if(line.startsWith("\u0060\u0060\u0060")||line.startsWith("~~~")){fenced=!fenced;i++;continue}
        if(!fenced&&line.contains('|')&&i+1<rawLines.size&&isTableSeparator(rawLines[i+1])){
            val headers=splitTableRow(line).take(4)
            if(headers.size>=2){
                val rows=mutableListOf<List<String>>()
                var j=i+2
                while(j<rawLines.size&&rows.size<maxTableRows){
                    val rowLine=rawLines[j].trim()
                    if(rowLine.isBlank()||!rowLine.contains('|'))break
                    val cells=splitTableRow(rowLine).take(headers.size).toMutableList()
                    while(cells.size<headers.size)cells.add("")
                    rows.add(cells)
                    j++
                }
                add(PreviewBlock.Table(headers,rows))
                i=j
                count+=minOf(maxLines,1+rows.size)
                continue
            }
        }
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
            else->line.trim('|').replace(Regex("\\s*\\|\\s*"),"  ·  ").let{PreviewLine(it,"text",site=firstSite(it))}
        }
        add(PreviewBlock.Line(next))
        count++
        i++
    }
}

@Composable
private fun MiniTableGrid(headers:List<String>,rows:List<List<String>>,compact:Boolean=true){
    val colors=MaterialTheme.colorScheme
    val isDark=LocalPlicoDark.current
    val borderColor=colors.outline.copy(alpha=if(isDark).52f else .62f)
    val headerBg=colors.primary.copy(alpha=if(isDark).16f else .10f)
    val bodyBg=colors.surfaceVariant.copy(alpha=if(isDark).28f else .22f)
    val cellTextSize=if(compact)10.5.sp else 12.5.sp
    val cellPadH=if(compact)6.dp else 9.dp
    val cellPadV=if(compact)3.dp else 6.dp
    val rowH=if(compact)20.dp else 28.dp
    val shape=RoundedCornerShape(if(compact)9.dp else 11.dp)
    Column(
        Modifier.fillMaxWidth()
            .clip(shape)
            .background(bodyBg)
            .then(Modifier.border(.75.dp,borderColor,shape)),
    ){
        Row(Modifier.fillMaxWidth().background(headerBg)){
            headers.forEachIndexed{ci,h->
                if(ci>0)Box(Modifier.width(.75.dp).height(rowH).background(borderColor))
                Text(
                    formatInlineMarkdown(h),
                    Modifier.weight(1f).padding(horizontal=cellPadH,vertical=cellPadV),
                    fontSize=cellTextSize,
                    fontWeight=FontWeight.SemiBold,
                    color=colors.onSurface,
                    maxLines=1,
                    overflow=TextOverflow.Ellipsis,
                )
            }
        }
        rows.forEach{row->
            Box(Modifier.fillMaxWidth().height(.75.dp).background(borderColor))
            Row(Modifier.fillMaxWidth()){
                row.forEachIndexed{ci,cell->
                    if(ci>0)Box(Modifier.width(.75.dp).height(rowH).background(borderColor))
                    Text(
                        formatInlineMarkdown(cell),
                        Modifier.weight(1f).padding(horizontal=cellPadH,vertical=cellPadV),
                        fontSize=cellTextSize,
                        color=colors.onSurfaceVariant,
                        maxLines=1,
                        overflow=TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private fun formatInlineMarkdown(raw:String, codeBg:androidx.compose.ui.graphics.Color?=null):AnnotatedString {
    val plain=raw
        .replace("&amp;","&")
        .replace(Regex("(?i)</?(?:span|mark|aside|div|u|sub|sup)\\b[^>]*>"),"")
        .replace(Regex("\\\\([_*~`\\[\\]()#+\\-|])"),"$1")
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
    val blocks=remember(markdown){parsePreviewBlocks(markdown,4,3)}
    val colors=MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(3.dp)){
        if(blocks.isEmpty())Text("Empty note",style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
        blocks.forEach{block->
            when(block){
                is PreviewBlock.Table->MiniTableGrid(block.headers,block.rows,compact=true)
                is PreviewBlock.Line->{
                    val line=block.line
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
    }
}

/**
 * Full-page formatted Compose preview shown during the shared-bounds morph so notes
 * look properly formatted from Frame 0 while the warm WebView finishes swapping.
 */
@Composable
internal fun FullNotePreview(markdown:String,modifier:Modifier=Modifier,maxLines:Int=24){
    val blocks=remember(markdown,maxLines){parsePreviewBlocks(markdown,maxLines,maxTableRows=if(maxLines>24)30 else 8)}
    val colors=MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(6.dp)){
        if(blocks.isEmpty()){
            Text("Write something, or type / for blocks…",fontFamily=PlicoBodyFont,fontSize=16.sp,color=colors.onSurfaceVariant.copy(alpha=.6f))
            return@Column
        }
        blocks.forEach{block->
            if(block is PreviewBlock.Table){
                MiniTableGrid(block.headers,block.rows,compact=false)
                return@forEach
            }
            val line=(block as PreviewBlock.Line).line
            val styled=remember(line,colors.surfaceVariant){formatInlineMarkdown(line.text,colors.surfaceVariant)}
            when(line.type){
                "heading"->{
                    val size=when(line.level){1->29.sp;2->23.sp;else->19.sp}
                    Row(Modifier.fillMaxWidth().padding(top=if(line.level==1)8.dp else 4.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        if(line.site!=null)PreviewSiteBadge(line.site,Modifier.size(18.dp))
                        Text(styled,fontFamily=PlicoDisplayFont,fontSize=size,fontWeight=FontWeight.SemiBold,lineHeight=(size.value*1.25f).sp,color=colors.onSurface)
                    }
                }
                "bullet","ordered"->Row(Modifier.fillMaxWidth().padding(start=10.dp),verticalAlignment=Alignment.Top,horizontalArrangement=Arrangement.spacedBy(10.dp)){
                    if(line.site!=null)PreviewSiteBadge(line.site,Modifier.padding(top=6.dp).size(15.dp))
                    else Text(if(line.type=="bullet")"\u2022" else line.prefix,fontFamily=PlicoBodyFont,fontSize=16.sp,color=colors.onSurface)
                    Text(styled,Modifier.weight(1f),fontFamily=PlicoBodyFont,fontSize=16.sp,lineHeight=26.sp,color=colors.onSurface)
                }
                "task"->Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.Top,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    PhIcon(if(line.checked)R.drawable.ph_check_square else R.drawable.ph_square,modifier=Modifier.padding(top=3.dp).size(20.dp),tint=if(line.checked)colors.primary else colors.onSurfaceVariant)
                    if(line.site!=null)PreviewSiteBadge(line.site,Modifier.padding(top=6.dp).size(15.dp))
                    Text(styled,Modifier.weight(1f),fontFamily=PlicoBodyFont,fontSize=16.sp,lineHeight=26.sp,color=if(line.checked)colors.onSurfaceVariant else colors.onSurface,textDecoration=if(line.checked)TextDecoration.LineThrough else null)
                }
                "quote"->Row(Modifier.fillMaxWidth().padding(vertical=4.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    Box(Modifier.width(3.dp).height(22.dp).clip(RoundedCornerShape(2.dp)).background(colors.primary))
                    if(line.site!=null)PreviewSiteBadge(line.site,Modifier.size(15.dp))
                    Text(styled,Modifier.weight(1f),fontFamily=PlicoBodyFont,fontSize=16.sp,lineHeight=26.sp,color=colors.onSurfaceVariant)
                }
                "embed"->Row(Modifier.fillMaxWidth().padding(vertical=4.dp).clip(RoundedCornerShape(12.dp)).background(colors.surfaceVariant.copy(alpha=.45f)).padding(horizontal=14.dp,vertical=12.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
                    PreviewSiteBadge(line.site?:"web",Modifier.size(18.dp))
                    Text(styled,Modifier.weight(1f),fontFamily=PlicoBodyFont,fontSize=15.sp,fontWeight=FontWeight.SemiBold,color=colors.onSurface,maxLines=2,overflow=TextOverflow.Ellipsis)
                }
                "code"->Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(colors.surfaceVariant.copy(alpha=.5f)).padding(horizontal=12.dp,vertical=6.dp)){
                    Text(line.text,fontFamily=FontFamily.Monospace,fontSize=14.sp,color=colors.onSurface)
                }
                else->if(line.site!=null)Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(7.dp)){
                    PreviewSiteBadge(line.site,Modifier.size(15.dp))
                    Text(styled,Modifier.weight(1f),fontFamily=PlicoBodyFont,fontSize=16.sp,lineHeight=26.sp,color=colors.onSurface)
                } else Text(styled,fontFamily=PlicoBodyFont,fontSize=16.sp,lineHeight=26.sp,color=colors.onSurface)
            }
        }
    }
}
