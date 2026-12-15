package com.glassgate.app
import org.junit.Assert.*
import org.junit.Test
class SessionStateTest {
 @Test fun zeroSecondsDoesNotRelockDuringHandoff(){
  var t=100L;val s=SessionState{t};val interval:(String)->Int={0}
  s.observe("target",interval);s.beginHandoff("target");s.observe("launcher",interval)
  assertTrue(s.valid("target"))
  t+=300;s.observe("target",interval);assertTrue(s.valid("target"))
  t+=10_000;s.observe("target",interval);assertTrue(s.valid("target"))
  s.observe("launcher",interval);assertFalse(s.valid("target"))
 }
 @Test fun delayStartsOnlyAfterActualDeparture(){
  var t=0L;val s=SessionState{t};val interval:(String)->Int={30}
  s.beginHandoff("a");s.observe("a",interval);t=100_000;s.observe("b",interval)
  t+=29_999;assertTrue(s.valid("a"));t++;assertFalse(s.valid("a"))
 }
 @Test fun failedHandoffExpiresAndDoesNotGrantOtherApps(){
  var t=0L;val s=SessionState{t};s.beginHandoff("a");s.observe("launcher"){0}
  assertFalse(s.valid("b"));t=4_000;assertFalse(s.valid("a"))
 }
 @Test fun screenOffClearsPendingAndActive(){
  val s=SessionState{0L};s.beginHandoff("a");s.observe("a"){0}
  assertTrue(s.valid("a"));s.beginHandoff("b");s.clear();assertFalse(s.valid("a"));assertFalse(s.valid("b"))
 }
}
