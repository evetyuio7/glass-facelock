package com.glassgate.app

import android.content.Context
import androidx.camera.core.ImageProxy
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceLandmark
import ai.onnxruntime.*
import java.nio.FloatBuffer
import kotlin.math.*

/** Local RGB sampling in upright image coordinates; no photos saved. */
internal class ColorFrame(image:ImageProxy){
 private val rot=image.imageInfo.rotationDegrees
 private val w=image.width;private val h=image.height
 val width=if(rot==90||rot==270)h else w
 val height=if(rot==90||rot==270)w else h
 private val planes=image.planes
 private val buffers=planes.map{it.buffer.duplicate()}
 private val starts=buffers.map{it.position()}
 private fun channel(i:Int,x:Int,y:Int):Float{
  val p=planes[i];return (buffers[i].get(starts[i]+y*p.rowStride+x*p.pixelStride).toInt() and 255).toFloat()
 }
 fun rgb(x:Int,y:Int,out:FloatArray,idx:Int,n:Int):Float{
  val xx=when(rot){90->y;180->w-1-x;270->w-1-y;else->x}
  val yy=when(rot){90->h-1-x;180->h-1-y;270->x;else->y}
  val l=channel(0,xx,yy);val u=channel(1,xx/2,yy/2)-128f;val v=channel(2,xx/2,yy/2)-128f
  val y1=(l-16f)*1.164f
  out[idx]=(y1+1.596f*v).coerceIn(0f,255f)
  out[n+idx]=(y1-.392f*u-.813f*v).coerceIn(0f,255f)
  out[2*n+idx]=(y1+2.017f*u).coerceIn(0f,255f)
  return l
 }
}
internal object SFaceEngine{
 data class Descriptor(val values:FloatArray,val light:Float)
 private val env by lazy{OrtEnvironment.getEnvironment()}
 private var session:OrtSession?=null
 @Synchronized private fun model(c:Context):OrtSession{
  session?.let{return it}
  val bytes=c.assets.open("sface.onnx").use{it.readBytes()}
  val opts=OrtSession.SessionOptions()
  try{
   opts.setIntraOpNumThreads(2)
   opts.setInterOpNumThreads(1)
   return env.createSession(bytes,opts).also{session=it}
  }finally{opts.close()}
 }
 @Synchronized fun describe(c:Context,frame:ColorFrame,face:Face):Descriptor?{
  val box=face.boundingBox
  if(box.width()<100||box.height()<100||box.left<0||box.top<0||box.right>frame.width||box.bottom>frame.height)return null
  fun point(type:Int)=face.getLandmark(type)?.position
  val e1=point(FaceLandmark.LEFT_EYE)?:return null;val e2=point(FaceLandmark.RIGHT_EYE)?:return null
  val nose=point(FaceLandmark.NOSE_BASE)?:return null
  val m1=point(FaceLandmark.LEFT_MOUTH)?:return null;val m2=point(FaceLandmark.RIGHT_MOUTH)?:return null
  val eyes=listOf(e1,e2).sortedBy{it.x};val mouths=listOf(m1,m2).sortedBy{it.x}
  val points=listOf(eyes[0],eyes[1],nose,mouths[0],mouths[1])
  val dest=arrayOf(floatArrayOf(38.2946f,51.6963f),floatArrayOf(73.5318f,51.5014f),floatArrayOf(56.0252f,71.7366f),floatArrayOf(41.5493f,92.3655f),floatArrayOf(70.7299f,92.2041f))
  // Least-squares similarity transform from canonical coordinates to camera coordinates.
  val dx=dest.map{it[0]}.average().toFloat();val dy=dest.map{it[1]}.average().toFloat()
  val sx=points.map{it.x}.average().toFloat();val sy=points.map{it.y}.average().toFloat()
  var den=0f;var a=0f;var b=0f
  for(i in 0..4){val x=dest[i][0]-dx;val y=dest[i][1]-dy;val u=points[i].x-sx;val v=points[i].y-sy;den+=x*x+y*y;a+=x*u+y*v;b+=x*v-y*u}
  if(den<=0)return null;a/=den;b/=den
  val scale=sqrt(a*a+b*b);if(scale<.65f||scale>8f)return null
  val n=112*112;val input=FloatArray(3*n)
  var sum=0f;var sum2=0f;var inside=0
  for(y in 0 until 112)for(x in 0 until 112){
   val xx=(sx+a*(x-dx)-b*(y-dy)).roundToInt();val yy=(sy+b*(x-dx)+a*(y-dy)).roundToInt()
   if(xx in 0 until frame.width&&yy in 0 until frame.height){
    val l=frame.rgb(xx,yy,input,y*112+x,n);sum+=l;sum2+=l*l;inside++
   }
  }
  if(inside<n*.90f)return null
  val light=sum/inside
  if(light !in 38f..225f||sum2/inside-light*light<80f)return null
  val net=model(c)
  val name=net.inputNames.first()
  val embedding=OnnxTensor.createTensor(env,FloatBuffer.wrap(input),longArrayOf(1,3,112,112)).use{tensor->
   net.run(mapOf(name to tensor)).use{out->
    val result=out[0].value
    when(result){
     is Array<*>->(result.firstOrNull() as? FloatArray)?.copyOf()
     is FloatArray->result.copyOf()
     else->null
    }
   }
  }?:return null
  if(embedding.size!=FaceSamples.LENGTH||embedding.any{!it.isFinite()})return null
  val norm=sqrt(embedding.sumOf{(it*it).toDouble()}).toFloat()
  if(norm<1e-6f)return null
  embedding.indices.forEach{embedding[it]/=norm}
  return Descriptor(embedding,light)
 }
 fun similarity(a:FloatArray,b:FloatArray):Float{
  if(a.size!=FaceSamples.LENGTH||b.size!=FaceSamples.LENGTH)return -1f
  var dot=0f;for(i in a.indices)dot+=a[i]*b[i];return dot
 }
}
