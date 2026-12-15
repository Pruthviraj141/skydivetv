package com.pruthvi.skydivetv.agent

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ScreenStateTest {
    private fun screen()=JSONObject("""{"revision":42,"packageName":"example.tv","focusedNodeId":"n.1","nodes":[{"id":"n.1","text":"Search","focused":true,"bounds":[0,10,100,50]}]}""")
    @Test fun parsesRealWireShape() {
        val state=ScreenState.parse(JSONObject(screen().toString()))
        assertEquals(42L,state.revision); assertEquals("Search",state.nodes.single().text)
        assertEquals("n.1",state.focusedNodeId)
    }
    @Test(expected=IllegalArgumentException::class) fun rejectsStaleActionRevision() { ScreenState.parse(screen()).requireRevision(41) }
    @Test(expected=IllegalArgumentException::class) fun rejectsDanglingFocus() { ScreenState.parse(screen().put("focusedNodeId","old-node")) }
}
