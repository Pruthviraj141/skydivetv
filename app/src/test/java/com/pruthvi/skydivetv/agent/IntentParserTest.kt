package com.pruthvi.skydivetv.agent
import org.junit.Assert.*
import org.junit.Test
class IntentParserTest {
 @Test fun multilingual() {
  assertEquals(AgentGoal("OPEN_APP",app="YouTube"),IntentParser.parse("Open YouTube").single())
  assertEquals("OPEN_APP",IntentParser.parse("YouTube kholo").single().intent)
  assertEquals("DOWN",IntentParser.parse("तीन वेळा खाली जा").single().direction)
  assertEquals(3,IntentParser.parse("Scroll down three times").single().count)
  assertEquals("SEARCH",IntentParser.parse("Search for Java tutorials").single().intent)
  assertEquals("PLAY_CONTENT",IntentParser.parse("Play Arijit Singh songs on YouTube").single().intent)
  assertEquals(AgentGoal("PLAY_CONTENT",app="YouTube",query="Marathi songs"),IntentParser.parse("Open YouTube and play Marathi songs").single())
  assertEquals(AgentGoal("PLAY_CONTENT",app="YouTube",query="CarryMinati",latest=true),IntentParser.parse("Open YouTube, search for CarryMinati and play his latest video.").single())
 }
}
