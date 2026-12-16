package com.pruthvi.skydivetv.agent

import java.text.Normalizer

data class AgentGoal(val intent:String,val target:String="",val direction:String="",val count:Int=1,val app:String="",val query:String="",val ordinal:Int=0,val latest:Boolean=false) {
    init { require(intent in allowed && direction in setOf("","UP","DOWN","LEFT","RIGHT") && count in 1..9 && ordinal in 0..9 && listOf(target,app,query).all { it.length<=200 }) }
    companion object { val allowed=setOf("OPEN_APP","SEARCH","PLAY_CONTENT","SELECT_ITEM","MOVE_FOCUS","SCROLL","GO_BACK","GO_HOME","TYPE_TEXT","PLAY","PAUSE","PLAY_PAUSE","NEXT_ITEM","PREVIOUS_ITEM","VOLUME_UP","VOLUME_DOWN","MUTE","READ_SCREEN","STOP","CANCEL","CORRECT_TASK","UNKNOWN") }
}
object IntentParser {
    private fun norm(s:String)=Normalizer.normalize(s.trim(),Normalizer.Form.NFKC).lowercase().replace(Regex("[!?.,।]+")," ").replace(Regex("\\s+")," ").trim()
    private fun count(s:String):Int = when {
        Regex("(?:^| )(three|teen|तीन|3)(?: |$)").containsMatchIn(s)->3
        Regex("(?:^| )(two|do|दोन|दो|2)(?: |$)").containsMatchIn(s)->2
        Regex("(?:^| )(four|चार|4)(?: |$)").containsMatchIn(s)->4
        else->1
    }
    fun parse(input:String, activeApp:String=""):List<AgentGoal> {
        val cleaned=input.trim().replace(Regex("(?i)^no[, ]+"),"").replace(Regex("(?i) instead[.!]?$"),"")
        if(cleaned!=input.trim()) return parse(cleaned,activeApp)
        val n=norm(input); if(n.isBlank()) return listOf(AgentGoal("UNKNOWN"))
        val c=count(n)
        Regex("(?i)^(?:(?:open|launch) (youtube|यूट्यूब)[, ]+)?search (?:for )?(.+?) and play (?:his|her|their|the) latest video[.!]?$",RegexOption.IGNORE_CASE).matchEntire(input.trim())?.let {
            return listOf(AgentGoal("PLAY_CONTENT",app=if(it.groupValues[1].isNotBlank()) "YouTube" else if(activeApp.contains("youtube",true)) "" else "YouTube",query=it.groupValues[2].trim(),latest=true))
        }
        Regex("(?i)^play (.+?)(?:'s|s)? latest video(?: on youtube)?[.!]?$",RegexOption.IGNORE_CASE).matchEntire(input.trim())?.let {
            return listOf(AgentGoal("PLAY_CONTENT",app="YouTube",query=it.groupValues[1].trim(),latest=true))
        }
        if(n in listOf("up","down","left","right")) return listOf(AgentGoal("MOVE_FOCUS",direction=n.uppercase()))
        if(n in listOf("ok","select focused item","play that","open it")) return listOf(AgentGoal("SELECT_ITEM",target="highlighted item"))
        Regex("(?i)^(?:select|play|open) (?:the )?(first|second|third|1|2|3) (?:video|item|one|(?:search )?result)$").matchEntire(n)?.let {
            val order=when(it.groupValues[1]) { "first","1"->1; "second","2"->2; else->3 }
            return listOf(AgentGoal("SELECT_ITEM",ordinal=order))
        }
        Regex("(?i)^(.+?) pe (.+?) (?:lagao|chalu karo)$").matchEntire(input.trim())?.let { return listOf(AgentGoal("PLAY_CONTENT",app=it.groupValues[1],query=it.groupValues[2])) }
        if(n=="मराठी गाणी लाव") return listOf(AgentGoal("PLAY_CONTENT",query="मराठी गाणी"))
        Regex("(?i)^(?:open |launch )(.+?) and play (.+)$").matchEntire(input.trim())?.let {
            return listOf(AgentGoal("PLAY_CONTENT",app=it.groupValues[1].trim(),query=it.groupValues[2].trim()))
        }
        Regex("(?i)^(?:open |launch )(.+?) and search (?:for )?(.+)$").matchEntire(input.trim())?.let {
            return listOf(AgentGoal("OPEN_APP",app=it.groupValues[1].trim()),AgentGoal("SEARCH",query=it.groupValues[2].trim()))
        }
        Regex("(?i)^go home,? open (.+?) and search for (.+)$").matchEntire(input.trim())?.let {
            return listOf(AgentGoal("GO_HOME"),AgentGoal("OPEN_APP",app=it.groupValues[1].trim()),AgentGoal("SEARCH",query=it.groupValues[2].trim()))
        }
        if(Regex("^(stop|cancel|रुको|थांब|band karo|बंद करो)(?:$| .*)").matches(n)) return listOf(AgentGoal("STOP"))
        if(Regex("^(go home|home|होम|ghar jao|घरी जा)$").matches(n)) return listOf(AgentGoal("GO_HOME"))
        if(Regex("^(go back|back|वापस|मागे जा|peeche jao)$").matches(n)) return listOf(AgentGoal("GO_BACK"))
        if(Regex("^(read|describe|what is on|screen|स्क्रीन|स्क्रीन वाच).*").matches(n)) return listOf(AgentGoal("READ_SCREEN"))
        if(Regex("(mute|म्यूट|आवाज बंद)").containsMatchIn(n)) return listOf(AgentGoal("MUTE"))
        if(Regex("(volume|आवाज|aawaz)").containsMatchIn(n)) return listOf(AgentGoal(if(Regex("(down|lower|कम|कमी|kam)").containsMatchIn(n)) "VOLUME_DOWN" else "VOLUME_UP",count=c))
        val direction=when { Regex("(down|niche|neeche|खाली|नीचे)").containsMatchIn(n)->"DOWN"; Regex("(up|upar|वर|ऊपर)").containsMatchIn(n)->"UP"; Regex("(left|डाव|बाएँ|baye)").containsMatchIn(n)->"LEFT"; Regex("(right|उजव|दाएँ|daye)").containsMatchIn(n)->"RIGHT"; else->"" }
        if(direction.isNotEmpty() && Regex("(scroll|move|go |जा|जाओ|jao|swipe|आगे)").containsMatchIn(n)) return listOf(AgentGoal(if(n.contains("scroll") || n.contains("swipe")) "SCROLL" else "MOVE_FOCUS",direction=direction,count=c))
        if(n=="play" || n=="चलाओ" || n=="लाव") return listOf(AgentGoal("PLAY"))
        if(n=="pause" || n=="थांबवा") return listOf(AgentGoal("PAUSE"))
        if(Regex("(next|अगला|पुढचा|dusra|दुसरा)").containsMatchIn(n) && !n.contains("search")) return listOf(AgentGoal("NEXT_ITEM"))
        if(Regex("(previous|पिछला|मागचा)").containsMatchIn(n)) return listOf(AgentGoal("PREVIOUS_ITEM"))
        val open=Regex("(?i)^(?:open |launch |खोलो |उघड |चालू कर |सुरू कर )(.+?)(?: (?:खोलो|उघड|open))?$").matchEntire(input.trim())
        if(open!=null) return listOf(AgentGoal("OPEN_APP",app=open.groupValues[1].trim()))
        Regex("(?i)^(.+?) (?:खोलो|उघड|kholo)$").matchEntire(input.trim())?.let { return listOf(AgentGoal("OPEN_APP",app=it.groupValues[1].trim())) }
        val search=Regex("(?i)^(?:search for |search |find |ढूंढो |शोधा )(.+)$").matchEntire(input.trim())
        if(search!=null) return listOf(AgentGoal("SEARCH",query=search.groupValues[1].trim()))
        val select=Regex("(?i)^(?:select |click |choose |निवडा |चुनो )(.+)$").matchEntire(input.trim())
        if(select!=null) return listOf(AgentGoal("SELECT_ITEM",target=select.groupValues[1].trim()))
        val type=Regex("(?i)^(?:type |write |लिखो |लिहा )(.+)$").matchEntire(input.trim())
        if(type!=null) return listOf(AgentGoal("TYPE_TEXT",target=type.groupValues[1].trim()))
        val play=Regex("(?i)^(?:play |लाव |चलाओ )(.+?)(?: (?:on|पर|वर) (youtube|यूट्यूब))?$").matchEntire(input.trim())
        if(play!=null) return listOf(AgentGoal("PLAY_CONTENT",app=if(play.groupValues[2].isNotEmpty()) "YouTube" else activeApp,query=play.groupValues[1].trim()))
        return listOf(AgentGoal("UNKNOWN"))
    }
}
