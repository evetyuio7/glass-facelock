package com.glassgate.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.SystemClock
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceLandmark
import java.util.concurrent.atomic.AtomicBoolean
import java.nio.ByteBuffer
import java.security.KeyStore
import java.util.concurrent.Executors
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.math.*
import kotlinx.coroutines.delay

/** Local experimental appearance template. Not a trained identity-recognition model. */
object FaceStore {
 private const val ALIAS="glassgate_face_template_v1"
 private const val LENGTH=24*24
 private const val SAMPLES=5
 private const val VERSION=2
 private fun prefs(c:Context)=c.getSharedPreferences("face_template",Context.MODE_PRIVATE)
 private fun key():SecretKey{
  val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
  (ks.getKey(ALIAS,null) as? SecretKey)?.let{return it}
  return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").run{
   init(KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());generateKey()
  }
 }
 fun save(c:Context,templates:List<FloatArray>){
  require(templates.size==SAMPLES&&templates.all{it.size==LENGTH&&it.all(Float::isFinite)})
  val data=ByteBuffer.allocate(templates.size*LENGTH*4)
  templates.forEach{a->a.forEach{data.putFloat(it)}}
  val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,key())
  val encrypted=cipher.doFinal(data.array())
  check(prefs(c).edit().putString("iv",Base64.encodeToString(cipher.iv,Base64.NO_WRAP)).putString("data",Base64.encodeToString(encrypted,Base64.NO_WRAP)).putInt("version",VERSION).commit())
  data.array().fill(0);Sessions.clear()
 }
 fun load(c:Context):List<FloatArray>?=try{
  val p=prefs(c);val raw=p.getString("data",null);val iv=p.getString("iv",null)
  if(raw==null||iv==null||p.getInt("version",0)!=VERSION)null else {
   val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,Base64.decode(iv,Base64.NO_WRAP)))
   val bytes=cipher.doFinal(Base64.decode(raw,Base64.NO_WRAP))
   require(bytes.size==SAMPLES*LENGTH*4)
   val buffer=ByteBuffer.wrap(bytes);val out=List(SAMPLES){FloatArray(LENGTH){buffer.getFloat()}};bytes.fill(0)
   require(out.all{a->a.all(Float::isFinite)});out
  }
 }catch(_:Exception){null}
 fun clear(c:Context){prefs(c).edit().clear().commit();try{KeyStore.getInstance("AndroidKeyStore").apply{load(null);deleteEntry(ALIAS)}}catch(_:Exception){}}
}
/** Read only the small aligned region from the Y plane; no full-frame bitmap. */
class LumaFrame(private val image:ImageProxy){
 private val rotation=image.imageInfo.rotationDegrees
 private val w=image.width;private val h=image.height
 val width=if(rotation==90||rotation==270)h else w
 val height=if(rotation==90||rotation==270)w else h
 private val plane=image.planes[0];private val buffer=plane.buffer.duplicate()
 private val start=buffer.position()
 fun sample(x:Int,y:Int):Float{
  val rx=when(rotation){90->y;180->w-1-x;270->w-1-y;else->x}
  val ry=when(rotation){90->h-1-x;180->h-1-y;270->x;else->y}
  return (buffer.get(start+ry*plane.rowStride+rx*plane.pixelStride).toInt() and 255).toFloat()
 }
}
object FaceMath {
 fun descriptor(frame:LumaFrame,face:Face):FloatArray?{
  val r=face.boundingBox
  if(r.width()<100||r.height()<100||r.left<0||r.top<0||r.right>frame.width||r.bottom>frame.height)return null
  val e1=face.getLandmark(FaceLandmark.LEFT_EYE)?.position?:return null
  val e2=face.getLandmark(FaceLandmark.RIGHT_EYE)?.position?:return null
  val left=if(e1.x<e2.x)e1 else e2;val right=if(e1.x<e2.x)e2 else e1
  val dx=right.x-left.x;val dy=right.y-left.y;val dist=sqrt(dx*dx+dy*dy)
  if(dist<32f||dist>r.width()*.85f)return null
  val ux=dx/dist;val uy=dy/dist;val cx=(left.x+right.x)/2;val cy=(left.y+right.y)/2
  val a=FloatArray(576)
  // Eye-aligned sampling reduces changes due to position, scale and small rotations.
  for(y in 0..23)for(x in 0..23){
   val xx=((x+.5f)/24f*1.95f-.975f)*dist
   val yy=((y+.5f)/24f*2.15f-.65f)*dist
   val px=cx+ux*xx-uy*yy;val py=cy+uy*xx+ux*yy
   if(px<0||py<0||px>=frame.width-1||py>=frame.height-1)return null
   val ix=px.toInt();val iy=py.toInt();val fx=px-ix;val fy=py-iy
   fun luma(xx:Int,yy:Int)=frame.sample(xx,yy)
   a[y*24+x]=(luma(ix,iy)*(1-fx)+luma(ix+1,iy)*fx)*(1-fy)+(luma(ix,iy+1)*(1-fx)+luma(ix+1,iy+1)*fx)*fy
  }
  val mean=a.average().toFloat();if(mean<38f||mean>225f)return null
  var variance=0f;for(v in a)variance+=(v-mean)*(v-mean)
  if(variance/a.size<80f)return null
  // Remove some slow lighting variation before normalization, retaining face structure.
  val out=FloatArray(a.size)
  for(y in 0..23)for(x in 0..23){
   var sum=0f;var n=0
   for(j in max(0,y-2)..min(23,y+2))for(i in max(0,x-2)..min(23,x+2)){sum+=a[j*24+i];n++}
   val k=y*24+x;out[k]=.75f*(a[k]-mean)+.25f*(a[k]-sum/n)
  }
  val norm=sqrt(out.sumOf{(it*it).toDouble()}.toFloat());if(norm<1f)return null
  for(i in out.indices)out[i]/=norm
  return out
 }
 fun similarity(a:FloatArray,b:FloatArray):Float{if(a.size!=b.size)return -1f;var n=0f;for(i in a.indices)n+=a[i]*b[i];return n}
}
class EnrollmentActivity:ComponentActivity(){
 companion object{
  private var allowedUntil=0L
  fun authorize(){allowedUntil=SystemClock.elapsedRealtime()+20_000}
  private fun consume():Boolean{val ok=allowedUntil>SystemClock.elapsedRealtime();allowedUntil=0;return ok}
 }
 override fun onCreate(savedInstanceState:Bundle?){
  super.onCreate(savedInstanceState);window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
  if(!consume()){finish();return}
  setContent{GlassTheme{
   var saved by remember{mutableStateOf(false)};var error by remember{mutableStateOf("")}
   Column(Modifier.fillMaxWidth().padding(20.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
    Text("Enroll experimental face",style=MaterialTheme.typography.headlineSmall)
    ScanGlyph(!saved&&error.isEmpty(),saved)
    Text("This is a basic local appearance match, not secure facial recognition. Lighting and lookalikes can cause mistakes. Never rely on it for sensitive apps.")
    if(saved){Text("Template saved");Button(onClick={finish()}){Text("Done")}}
    else if(error.isNotEmpty()){Text(error);Button(onClick={finish()}){Text("Close")}}
    else FaceScanner(true,emptyList(),onDone={samples->
     try{FaceStore.save(this@EnrollmentActivity,samples);saved=true}catch(_:Exception){error="Could not save the encrypted template."}
    },onError={error=it},onCancel={finish()})
   }
  }}
 }
}
@androidx.annotation.OptIn(androidx.camera.core.ExperimentalGetImage::class)
@Composable internal fun FaceScanner(enroll:Boolean,templates:List<FloatArray>,onDone:(List<FloatArray>)->Unit,onError:(String)->Unit,onCancel:()->Unit){
 val context=LocalContext.current
 val activity=context as ComponentActivity
 var permission by remember{mutableStateOf(ContextCompat.checkSelfPermission(context,Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED)}
 val request=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){permission=it}
 var status by remember{mutableStateOf("Look straight at the front camera")}
 var count by remember{mutableIntStateOf(0)}
 val latestDone by rememberUpdatedState(onDone)
 val latestError by rememberUpdatedState(onError)
 if(!permission){
  Text("Camera access is needed only for visible face scanning. No camera frames are saved or sent.")
  Button(onClick={request.launch(Manifest.permission.CAMERA)}){Text("Allow camera")}
  TextButton(onClick=onCancel){Text("Cancel / use PIN")}
  return
 }
 Text("Front camera active",style=MaterialTheme.typography.labelMedium)
 Text(status,style=MaterialTheme.typography.bodyMedium)
 if(enroll)LinearProgressIndicator(progress={count/5f},modifier=Modifier.fillMaxWidth())
 TextButton(onClick=onCancel){Text(if(enroll)"Cancel" else "Use PIN instead")}
 LaunchedEffect(Unit){delay(if(enroll)45_000 else 16_000);latestError("Scan timed out. Try again or use PIN.")}
 DisposableEffect(activity){
  val executor=Executors.newSingleThreadExecutor()
  val detector=FaceDetection.getClient(FaceDetectorOptions.Builder().setPerformanceMode(if(enroll)FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE else FaceDetectorOptions.PERFORMANCE_MODE_FAST)
   .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
   .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL).enableTracking().build())
  val future=ProcessCameraProvider.getInstance(context)
  var provider:ProcessCameraProvider?=null
  val disposed=AtomicBoolean(false);val completed=AtomicBoolean(false);var openSeen=false;var closedSeen=false;var blinkAt=0L;var lastSample=0L;var tracked:Int?=null
  val samples=mutableListOf<FloatArray>()
  var good=0
  val main=ContextCompat.getMainExecutor(context)
  val analysis=ImageAnalysis.Builder().setTargetResolution(android.util.Size(640,480)).setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
  analysis.setAnalyzer(executor){image->
   if(disposed.get()||completed.get()){image.close();return@setAnalyzer}
   try{
    val media=image.image
    if(media==null){image.close();return@setAnalyzer}
    val frame=LumaFrame(image)
    detector.process(InputImage.fromMediaImage(media,image.imageInfo.rotationDegrees)).addOnSuccessListener(main){faces->
     if(disposed.get()||completed.get())return@addOnSuccessListener
     val face=faces.singleOrNull()
     if(face==null||abs(face.headEulerAngleY)>18||abs(face.headEulerAngleZ)>18||abs(face.headEulerAngleX)>20){
      openSeen=false;closedSeen=false;blinkAt=0;good=0;tracked=null;status="Look straight at the camera · one face";return@addOnSuccessListener
     }
     if(tracked!=null&&face.trackingId!=tracked){openSeen=false;closedSeen=false;blinkAt=0;good=0}
     tracked=face.trackingId
     val l=face.leftEyeOpenProbability;val r=face.rightEyeOpenProbability
     val now=SystemClock.elapsedRealtime()
     if(l!=null&&r!=null){
      if(l>.7f&&r>.7f){if(openSeen&&closedSeen){blinkAt=now;closedSeen=false};openSeen=true}
      else if(openSeen&&l<.35f&&r<.35f)closedSeen=true
     }
     if(!enroll&&(blinkAt==0L||now-blinkAt>3500)){status="Blink once, then look straight ahead";good=0;return@addOnSuccessListener}
     if(l==null||r==null||l<.65f||r<.65f){good=0;return@addOnSuccessListener}
     val d=try{FaceMath.descriptor(frame,face)}catch(_:Exception){null}
     if(d==null){good=0;status="Move a little closer into even lighting";return@addOnSuccessListener}
     if(enroll){
      if(now-lastSample>850&&l!=null&&r!=null&&l>.7f&&r>.7f){
       samples.add(d);lastSample=now;count=samples.size;status="Captured ${samples.size}/5 · slightly vary your head position"
       if(samples.size==5){completed.set(true);latestDone(samples.toList())}
      }
     }else{
      val scores=templates.map{FaceMath.similarity(it,d)}.sortedDescending()
      if(scores.size>=2&&scores[0]>=.86f&&scores[1]>=.80f){good++;status="Checking local face template…";if(good>=3){completed.set(true);latestDone(emptyList())}}
      else{good=0;status="Face not matched · try steady lighting or use PIN"}
     }
    }.addOnFailureListener(main){if(!disposed.get()&&!completed.get())status="Face detection unavailable"}
     .addOnCompleteListener(main){image.close()}
   }catch(_:Exception){image.close();main.execute{if(!disposed.get()&&!completed.get())latestError("Camera frame unavailable.")}}
  }
  future.addListener({
   if(!disposed.get())try{
    provider=future.get()
    // Analysis only: no preview surface, and the OS camera indicator stays visible.
    provider!!.bindToLifecycle(activity,CameraSelector.DEFAULT_FRONT_CAMERA,analysis)
   }catch(_:Exception){latestError("Front camera unavailable. Use PIN.")}
  },main)
  onDispose{disposed.set(true);analysis.clearAnalyzer();provider?.unbind(analysis);detector.close();executor.shutdown()}
 }
}
