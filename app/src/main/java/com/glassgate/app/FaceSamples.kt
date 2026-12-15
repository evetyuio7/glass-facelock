package com.glassgate.app

import java.nio.ByteBuffer
import kotlin.math.abs

enum class CaptureGroup(val title:String,val instruction:String){
 FRONT("Straight ahead","Look directly at the front camera in normal indoor light."),
 LEFT("Slight left angle","Turn slightly toward your left. Keep both eyes visible."),
 RIGHT("Slight right angle","Turn slightly toward your right. Keep both eyes visible."),
 DIM("Dim lighting","Choose a comfortably dim room where your face remains visible."),
 BRIGHT("Bright lighting","Use even, brighter room lighting. Avoid direct glare."),
 ALTERNATE("Alternate appearance","Capture your usual alternative hairstyle or glasses, if applicable.")
}
data class FaceSample(val group:CaptureGroup,val yaw:Float,val light:Float,val values:FloatArray)
object FaceSamples{
 const val LENGTH=576
 const val PER_GROUP=5
 const val MAX=30
 private const val BYTES=12+LENGTH*4
 fun valid(s:FaceSample):Boolean=s.values.size==LENGTH&&s.values.all(Float::isFinite)&&
   s.yaw.isFinite()&&abs(s.yaw)<=18f&&s.light.isFinite()&&s.light in 38f..225f
 fun validate(samples:List<FaceSample>){
  require(samples.size<=MAX&&samples.all(::valid))
  require(samples.groupingBy{it.group}.eachCount().values.all{it<=PER_GROUP})
 }
 fun replaceGroup(old:List<FaceSample>,group:CaptureGroup,new:List<FaceSample>):List<FaceSample>{
  require(new.size==PER_GROUP&&new.all{it.group==group})
  return (old.filter{it.group!=group}+new).also(::validate)
 }
 fun appendGroup(old:List<FaceSample>,group:CaptureGroup,new:List<FaceSample>):List<FaceSample>{
  require(new.isNotEmpty()&&new.all{it.group==group})
  return (old+new).also(::validate)
 }
 fun encode(samples:List<FaceSample>):ByteArray{
  validate(samples)
  val buf=ByteBuffer.allocate(4+samples.size*BYTES)
  buf.putInt(samples.size)
  samples.forEach{s->buf.putInt(s.group.ordinal);buf.putFloat(s.yaw);buf.putFloat(s.light);s.values.forEach{buf.putFloat(it)}}
  return buf.array()
 }
 fun decode(bytes:ByteArray,version:Int):List<FaceSample>{
  val buf=ByteBuffer.wrap(bytes)
  val result=if(version==2){
   require(bytes.size==5*LENGTH*4)
   List(5){FaceSample(CaptureGroup.FRONT,0f,128f,FloatArray(LENGTH){buf.getFloat()})}
  }else{
   require(version==3&&bytes.size>=4)
   val n=buf.getInt()
   require(n in 0..MAX&&bytes.size==4+n*BYTES)
   List(n){
    val group=CaptureGroup.entries[buf.getInt()];val yaw=buf.getFloat();val light=buf.getFloat()
    FaceSample(group,yaw,light,FloatArray(LENGTH){buf.getFloat()})
   }
  }
  validate(result);return result
 }
 // Consider similar pose/illumination first. Never lower the match thresholds.
 // If fewer than two contextual samples exist, the other enrolled samples are still available.
 fun candidates(samples:List<FaceSample>,yaw:Float,light:Float):List<FaceSample>{
  if(samples.size<2)return samples
  val ranked=samples.sortedBy{abs(it.yaw-yaw)*2.5f+abs(it.light-light)*.18f}
  val near=ranked.filter{abs(it.yaw-yaw)<=12f&&abs(it.light-light)<=65f}
  return if(near.size>=2)near else ranked
 }
 fun poseAllowed(group:CaptureGroup,yaw:Float):Boolean=when(group){
  CaptureGroup.LEFT->yaw in 8f..18f
  CaptureGroup.RIGHT->yaw in -18f..-8f
  else->abs(yaw)<=10f
 }
}
