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
  assertEquals(2,IntentParser.parse("Select the second search result").single().ordinal)
 }
 @Test fun usesChildTitleForClickableTvCardWithoutCollectionMetadata() {
  val s=JSONObject("""{"revision":2,"nodes":[
    {"id":"n.1","parentId":"n","text":"","enabled":true,"clickable":true,"bounds":[0,100,200,220]},
    {"id":"n.1.0","parentId":"n.1","text":"Marathi Songs","enabled":true,"clickable":false,"bounds":[0,150,200,180]},
    {"id":"n.2","parentId":"n","text":"Java Tutorials","enabled":true,"clickable":true,"bounds":[210,100,410,220]}]}""")
  assertEquals("n.1",Navigation.target(s,"Marathi Songs")?.getString("id"))
  assertEquals(2,Navigation.content(s).size)
 }
}
