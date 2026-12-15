package com.pruthvi.skydivetv.agent
import org.json.JSONObject
import org.junit.Test
import org.junit.Assert.*
class NavigationTest {
 private fun screen()=JSONObject("""{"revision":1,"nodes":[{"id":"n.1","text":"Search","enabled":true,"clickable":true,"bounds":[0,0,40,40]}]}""")
 private fun decision()=JSONObject("""{"status":"CONTINUE","action":"CLICK_NODE","targetId":"n.1","text":"","expected":"Search opens","confidence":0.9}""")
 @Test fun matchesObservedTarget() { assertEquals("n.1",Navigation.target(screen(),"search")?.getString("id")) }
 @Test(expected=IllegalArgumentException::class) fun rejectsInventedTarget() { PlannerDecision.parse(decision().put("targetId","not-real"),screen()) }
 @Test(expected=IllegalArgumentException::class) fun rejectsArbitraryAction() { PlannerDecision.parse(decision().put("action","SHELL"),screen()) }
 @Test fun compoundsAndOrdinals() {
  assertEquals(2,IntentParser.parse("Open YouTube and search for Simon and Garfunkel").size)
  assertEquals("Simon and Garfunkel",IntentParser.parse("Open YouTube and search for Simon and Garfunkel")[1].query)
  assertEquals(2,IntentParser.parse("Play the second video").single().ordinal)
 }
}
