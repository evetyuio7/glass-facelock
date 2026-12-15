package com.glassgate.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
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
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.face.Face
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
  require(templates.size==3&&templates.all{it.size==LENGTH&&it.all(Float::isFinite)})
  val data=ByteBuffer.allocate(templates.size*LENGTH*4)
  templates.forEach{a->a.forEach{data.putFloat(it)}}
  val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,key())
  val encrypted=cipher.doFinal(data.array())
  check(prefs(c).edit().putString("iv",Base64.encodeToString(cipher.iv,Base64.NO_WRAP)).putString("data",Base64.encodeToString(encrypted,Base64.NO_WRAP)).commit())
  data.array().fill(0);Sessions.clear()
 }
 fun load(c:Context):List<FloatArray>?=try{
  val p=prefs(c);val raw=p.getString("data",null);val iv=p.getString("iv",null)
  if(raw==null||iv==null)null else {
   val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,Base64.decode(iv,Base64.NO_WRAP)))
   val bytes=cipher.doFinal(Base64.decode(raw,Base64.NO_WRAP))
   require(bytes.size==3*LENGTH*4)
   val buffer=ByteBuffer.wrap(bytes);val out=List(3){FloatArray(LENGTH){buffer.getFloat()}};bytes.fill(0)
   require(out.all{a->a.all(Float::isFinite)});out
  }
 }catch(_:Exception){null}
 fun clear(c:Context){prefs(c).edit().clear().commit();try{KeyStore.getInstance("AndroidKeyStore").apply{load(null);deleteEntry(ALIAS)}}catch(_:Exception){}}
}
object FaceMath {
 fun descriptor(bitmap:Bitmap,face:Face):FloatArray?{
  val r=face.boundingBox
  if(r.width()<90||r.height()<90||r.left<0||r.top<0||r.right>bitmap.width||r.bottom>bitmap.height)return null
  val a=FloatArray(576)
  // Sample an inner face rectangle; do not store image pixels or camera frames.
  for(y in 0..23)for(x in 0..23){
   val px=(r.left+r.width()*(.12f+.76f*(x+.5f)/24)).toInt().coerceIn(0,bitmap.width-1)
   val py=(r.top+r.height()*(.10f+.80f*(y+.5f)/24)).toInt().coerceIn(0,bitmap.height-1)
   a[y*24+x]=android.graphics.Color.red(bitmap.getPixel(px,py)).toFloat()
  }
  val mean=a.average().toFloat();var sum=0f
  for(i in a.indices){a[i]-=mean;sum+=a[i]*a[i]}
  if(sum<5000f)return null
  val norm=sqrt(sum);for(i in a.indices)a[i]/=norm
  return a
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
@Composable internal fun FaceScanner(enroll:Boolean,templates:List<FloatArray>,onDone:(List<FloatArray>)->Unit,onError:(String)->Unit,onCancel:()->Unit){
 val context=LocalContext.current
 val activity=context as ComponentActivity
 var permission by remember{mutableStateOf(ContextCompat.checkSelfPermission(context,Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED)}
 val request=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){permission=it}
 var status by remember{mutableStateOf("Position one face in the frame")}
 var count by remember{mutableIntStateOf(0)}
 val latestDone by rememberUpdatedState(onDone)
 val latestError by rememberUpdatedState(onError)
 if(!permission){
  Text("Camera access is needed only for visible face scanning. No camera frames are saved or sent.")
  Button(onClick={request.launch(Manifest.permission.CAMERA)}){Text("Allow camera")}
  TextButton(onClick=onCancel){Text("Cancel / use PIN")}
  return
 }
 val view=remember{PreviewView(context).apply{scaleType=PreviewView.ScaleType.FILL_CENTER;implementationMode=PreviewView.ImplementationMode.COMPATIBLE}}
 AndroidView(factory={view},modifier=Modifier.fillMaxWidth().height(156.dp))
 Text(status,style=MaterialTheme.typography.bodyMedium)
 if(enroll)LinearProgressIndicator(progress={count/3f},modifier=Modifier.fillMaxWidth())
 TextButton(onClick=onCancel){Text(if(enroll)"Cancel" else "Use PIN instead")}
 LaunchedEffect(Unit){delay(if(enroll)40_000 else 12_000);latestError("Scan timed out. Try again or use PIN.")}
 DisposableEffect(view){
  val executor=Executors.newSingleThreadExecutor()
  val detector=FaceDetection.getClient(FaceDetectorOptions.Builder().setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
   .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL).build())
  val future=ProcessCameraProvider.getInstance(context)
  var provider:ProcessCameraProvider?=null
  var disposed=false;var completed=false;var openSeen=false;var closedSeen=false;var blinkAt=0L;var lastSample=0L
  val samples=mutableListOf<FloatArray>()
  var good=0
  val main=ContextCompat.getMainExecutor(context)
  val analysis=ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
  analysis.setAnalyzer(executor){image->
   if(disposed||completed){image.close();return@setAnalyzer}
   var bitmap:Bitmap?=null
   try{
    val w=image.width;val h=image.height;val plane=image.planes[0];val buf=plane.buffer;val stride=plane.rowStride;val step=plane.pixelStride
    val pixels=IntArray(w*h)
    val start=buf.position()
    for(y in 0 until h)for(x in 0 until w){val g=buf.get(start+y*stride+x*step).toInt() and 255;pixels[y*w+x]=(0xff000000.toInt() or (g shl 16) or (g shl 8) or g)}
    val raw=Bitmap.createBitmap(pixels,w,h,Bitmap.Config.ARGB_8888)
    bitmap=if(image.imageInfo.rotationDegrees==0)raw else Bitmap.createBitmap(raw,0,0,w,h,Matrix().apply{postRotate(image.imageInfo.rotationDegrees.toFloat())},true).also{if(it!==raw)raw.recycle()}
    val frame=bitmap!!
    detector.process(InputImage.fromBitmap(frame,0)).addOnSuccessListener(main){faces->
     if(disposed||completed)return@addOnSuccessListener
     val face=faces.singleOrNull()
     if(face==null||abs(face.headEulerAngleY)>18||abs(face.headEulerAngleZ)>18||abs(face.headEulerAngleX)>20){
      openSeen=false;closedSeen=false;blinkAt=0;good=0;status="Look straight at the camera · one face";return@addOnSuccessListener
     }
     val l=face.leftEyeOpenProbability;val r=face.rightEyeOpenProbability
     val now=SystemClock.elapsedRealtime()
     if(l!=null&&r!=null){
      if(l>.7f&&r>.7f){if(openSeen&&closedSeen){blinkAt=now;closedSeen=false};openSeen=true}
      else if(openSeen&&l<.35f&&r<.35f)closedSeen=true
     }
     val d=FaceMath.descriptor(frame,face)
     if(d==null){status="Move into even lighting";return@addOnSuccessListener}
     if(enroll){
      if(now-lastSample>650&&l!=null&&r!=null&&l>.7f&&r>.7f){
       samples.add(d);lastSample=now;count=samples.size;status="Captured ${samples.size}/3 · stay facing camera"
       if(samples.size==3){completed=true;latestDone(samples.toList())}
      }
     }else{
      if(blinkAt==0L||now-blinkAt>3500){status="Blink once, then look straight ahead";good=0;return@addOnSuccessListener}
      val score=templates.maxOfOrNull{FaceMath.similarity(it,d)}?:-1f
      if(score>=.86f){good++;status="Checking local face template…";if(good>=3){completed=true;latestDone(emptyList())}}
      else{good=0;status="Face not matched · try steady lighting or use PIN"}
     }
    }.addOnFailureListener(main){if(!disposed&&!completed)status="Face detection unavailable"}
     .addOnCompleteListener(main){frame.recycle();image.close()}
   }catch(_:Exception){bitmap?.recycle();image.close();main.execute{if(!disposed&&!completed)latestError("Camera frame unavailable.")}}
  }
  future.addListener({
   if(!disposed)try{
    provider=future.get()
    val preview=Preview.Builder().build().also{it.setSurfaceProvider(view.surfaceProvider)}
    provider!!.bindToLifecycle(activity,CameraSelector.DEFAULT_FRONT_CAMERA,preview,analysis)
   }catch(_:Exception){latestError("Front camera unavailable. Use PIN.")}
  },main)
  onDispose{disposed=true;analysis.clearAnalyzer();provider?.unbindAll();detector.close();executor.shutdown()}
 }
}
