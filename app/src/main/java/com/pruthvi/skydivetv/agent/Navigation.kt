package com.pruthvi.skydivetv.agent

import org.json.JSONObject
import java.text.Normalizer

/** Pure matching and ephemeral focus transitions, scoped to the observed layout. */
object Navigation {
    fun normal(text:String)=Normalizer.normalize(text,Normalizer.Form.NFKC).lowercase().replace(Regex("[^\\p{L}\\p{N}]+")," ").trim()
    fun label(n:JSONObject)=n.optString("text").ifBlank { n.optString("description") }
    fun nodes(s:JSONObject)=s.optJSONArray("nodes")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.orEmpty()
    fun signature(n:JSONObject)=listOf(n.optString("resourceId"),normal(label(n)),n.optJSONArray("bounds").toString()).joinToString("|")
    fun score(label:String,target:String):Int {
        val a=normal(label); val b=normal(target)
        if(a.isBlank() || b.isBlank()) return 0
        if(a==b) return 100
        if(a.contains(b)) return 80
        val words=b.split(" ").toSet(); return (60*words.count { it in a.split(" ") }/words.size)
    }
    fun target(s:JSONObject,name:String):JSONObject? {
        val ranked=nodes(s).filter { it.optBoolean("enabled") && !it.optBoolean("password") }.map { it to (score(label(it),name)+(if(it.optBoolean("clickable")) 12 else 0)) }.filter { it.second>=60 }.sortedByDescending { it.second }
        if(ranked.isEmpty() || (ranked.size>1 && ranked[0].second-ranked[1].second<10)) return null
        return ranked.first().first
    }
    fun content(s:JSONObject):List<JSONObject> {
        val groups=nodes(s).filter { it.optBoolean("enabled") && it.optBoolean("clickable") && label(it).length>3 && it.optBoolean("collectionItem") }
            .groupBy { it.optString("parentId") }
        return groups.values.maxByOrNull { it.size }?.sortedWith(compareBy({ it.optInt("row") },{ it.optInt("column") })) ?: emptyList()
    }
    fun appAlias(name:String)=when(normal(name)) { "yt","यूट्यूब","youtube"->"youtube"; "hotstar","jio hotstar","jiohotstar"->"jiohotstar"; "prime","prime video"->"prime video"; else->normal(name) }
}
class FocusGraph {
    private var layout=""
    private val edges=mutableMapOf<String,MutableMap<String,String>>()
    fun scope(screen:JSONObject) {
        val key=screen.optString("packageName")+screen.optJSONArray("windows")+Navigation.nodes(screen).map { Navigation.signature(it) }.sorted().joinToString()
        if(layout!=key) { edges.clear(); layout=key }
    }
    fun record(from:String,direction:String,to:String) { if(from!=to && edges.size<120) edges.getOrPut(from){mutableMapOf()}[direction]=to }
    fun route(from:String,target:String):String? {
        val queue=ArrayDeque<Pair<String,String>>(); val seen=mutableSetOf(from)
        edges[from]?.forEach { (d,to)->queue.add(to to d) }
        while(queue.isNotEmpty()) { val (at,first)=queue.removeFirst(); if(at==target) return first; if(seen.add(at)) edges[at]?.values?.forEach { queue.add(it to first) } }
        return null
    }
}

data class PlannerDecision(val status:String,val action:String,val targetId:String,val text:String,val expected:String,val confidence:Double) {
    companion object {
        val actions=listOf("OBSERVE","UP","DOWN","LEFT","RIGHT","OK","BACK","CLICK_NODE","FOCUS_NODE","TYPE_TEXT","WAIT")
        val statuses=listOf("CONTINUE","COMPLETED","NEED_OBSERVATION","NEED_CLARIFICATION","RECOVER","FAILED","CANCELLED")
        fun parse(j:JSONObject,s:JSONObject):PlannerDecision {
            val d=PlannerDecision(j.getString("status"),j.getString("action"),j.getString("targetId"),j.getString("text"),j.getString("expected"),j.getDouble("confidence"))
            require(d.status in statuses && d.action in actions && d.text.length<=200 && d.confidence in 0.0..1.0 && d.expected.length<=200)
            if(d.action in listOf("CLICK_NODE","FOCUS_NODE")) require(Navigation.nodes(s).any { it.optString("id")==d.targetId && it.optBoolean("enabled") && !it.optBoolean("password") }) { "Planner target unavailable" }
            return d
        }
    }
}
