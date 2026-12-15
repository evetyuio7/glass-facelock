package com.glassgate.app
import org.junit.Assert.*
import org.junit.Test
class VisitFilterTest {
 @Test fun transientDepartureCancelled(){
  val f=VisitFilter()
  assertTrue(f.offer("target"));assertTrue(f.commit("target"))
  assertTrue(f.offer("other"));assertFalse(f.offer("target"))
  assertFalse(f.commit("other"));assertFalse(f.offer("target"))
 }
 @Test fun duplicateEventsDoNotRestartDebounce(){
  val f=VisitFilter();assertTrue(f.offer("target"));assertFalse(f.offer("target"));assertTrue(f.commit("target"))
  assertFalse(f.offer("target"))
 }
 @Test fun realDepartureAllowsNewVisit(){
  val f=VisitFilter();assertTrue(f.offer("a"));assertTrue(f.commit("a"))
  assertTrue(f.offer("home"));assertTrue(f.commit("home"))
  assertTrue(f.offer("a"));assertTrue(f.commit("a"))
 }
 @Test fun pendingCallbackCannotCommitAfterReset(){
  val f=VisitFilter();assertTrue(f.offer("a"));f.reset();assertFalse(f.commit("a"))
 }
}
