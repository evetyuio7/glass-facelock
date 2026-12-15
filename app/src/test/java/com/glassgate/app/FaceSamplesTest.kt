package com.glassgate.app
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
class FaceSamplesTest{
 private fun group(g:CaptureGroup,yaw:Float=0f,light:Float=128f)=List(5){FaceSample(g,yaw,light,FloatArray(576){i->(i%7)/10f})}
 @Test fun legacyMigration(){
  val bytes=ByteBuffer.allocate(5*576*4).apply{repeat(5*576){putFloat(.1f)}}.array()
  val old=FaceSamples.decode(bytes,2);assertEquals(5,old.size);assertTrue(old.all{it.group==CaptureGroup.FRONT})
  val round=FaceSamples.decode(FaceSamples.encode(old),3)
  assertArrayEquals(old[0].values,round[0].values,0f)
 }
 @Test fun replaceKeepsOtherGroups(){
  val old=group(CaptureGroup.FRONT)+group(CaptureGroup.DIM,light=80f)
  val next=FaceSamples.replaceGroup(old,CaptureGroup.DIM,group(CaptureGroup.DIM,light=95f))
  assertEquals(10,next.size);assertEquals(5,next.count{it.group==CaptureGroup.FRONT})
  assertTrue(next.filter{it.group==CaptureGroup.DIM}.all{it.light==95f})
 }
 @Test fun sampleLimitAndAppend(){
  val a=group(CaptureGroup.FRONT).take(4)
  assertEquals(5,FaceSamples.appendGroup(a,CaptureGroup.FRONT,group(CaptureGroup.FRONT).take(1)).size)
  try{FaceSamples.appendGroup(a,CaptureGroup.FRONT,group(CaptureGroup.FRONT));fail("must reject overflow")}catch(_:IllegalArgumentException){}
 }
 @Test fun matchingUsesContext(){
  val all=group(CaptureGroup.FRONT,0f,160f)+group(CaptureGroup.LEFT,16f,80f)
  val near=FaceSamples.candidates(all,16f,80f)
  assertEquals(5,near.size);assertTrue(near.all{it.group==CaptureGroup.LEFT})
 }
 @Test fun angleGroupsAndEmptyStore(){
  assertTrue(FaceSamples.poseAllowed(CaptureGroup.LEFT,12f));assertFalse(FaceSamples.poseAllowed(CaptureGroup.LEFT,-12f))
  assertTrue(FaceSamples.poseAllowed(CaptureGroup.RIGHT,-12f));assertFalse(FaceSamples.poseAllowed(CaptureGroup.FRONT,17f))
  assertTrue(FaceSamples.decode(FaceSamples.encode(emptyList()),3).isEmpty())
 }
}
