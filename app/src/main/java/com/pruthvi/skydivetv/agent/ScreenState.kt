package com.pruthvi.skydivetv.agent

import org.json.JSONObject

/** Revision-scoped values only; no AccessibilityNodeInfo references cross the network. */
data class ScreenState(val revision: Long, val packageName: String?, val focusedNodeId: String?, val nodes: List<Node>) {
    data class Node(val id: String, val text: String, val bounds: List<Int>, val focused: Boolean)
    fun requireRevision(expected: Long) { require(expected==revision) { "Stale screen revision" } }
    companion object {
        fun parse(json: JSONObject): ScreenState {
            val rev=json.getLong("revision"); require(rev>=0)
            val array=json.getJSONArray("nodes"); require(array.length()<=240)
            val nodes=(0 until array.length()).map { index ->
                val n=array.getJSONObject(index)
                val bounds=n.getJSONArray("bounds"); require(bounds.length()==4)
                Node(n.getString("id"),n.optString("text"), (0..3).map { bounds.getInt(it) }, n.optBoolean("focused"))
            }
            require(nodes.map { it.id }.distinct().size==nodes.size)
            val focus=json.optString("focusedNodeId").takeIf { it.isNotBlank() }
            require(focus==null || nodes.any { it.id==focus })
            return ScreenState(rev,json.optString("packageName").takeIf { it.isNotBlank() },focus,nodes)
        }
    }
}
