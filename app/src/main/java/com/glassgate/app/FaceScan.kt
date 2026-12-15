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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.math.*
import kotlinx.coroutines.delay

/** Local experimental appearance template. Not a trained identity-recognition model. */
object FaceStore {
 private const val ALIAS="glassgate_face_template_v1"
 private const val VERSION=3
 private fun prefs(c:Context)=c.getSharedPreferences("face_template",Context.MODE_PRIVATE)
 private fun key():SecretKey{
  val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
  (ks.getKey(ALIAS,null) as? SecretKey)?.let{return it}
  return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").run{
   init(KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());generateKey()
  }
 }
 @Synchronized fun save(c:Context,samples:List<FaceSample>){
  val data=FaceSamples.encode(samples)
  try{
   val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,key())
   val encrypted=cipher.doFinal(data)
   check(prefs(c).edit().putString("iv",Base64.encodeToString(cipher.iv,Base64.NO_WRAP)).putString("data",Base64.encodeToString(encrypted,Base64.NO_WRAP)).putInt("version",VERSION).commit())
   Sessions.clear()
  }finally{data.fill(0)}
 }
 @Synchronized fun load(c:Context):List<FaceSample>?=try{
  val p=prefs(c);val raw=p.getString("data",null);val iv=p.getString("iv",null);val version=p.getInt("version",0)
  if(raw==null||iv==null||version !in 2..VERSION)null else {
   val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,Base64.decode(iv,Base64.NO_WRAP)))
   val bytes=cipher.doFinal(Base64.decode(raw,Base64.NO_WRAP))
   try{FaceSamples.decode(bytes,version)}finally{bytes.fill(0)}
  }
 }catch(_:Exception){null}
 @Synchronized fun clear(c:Context){prefs(c).edit().clear().commit();try{KeyStore.getInstance("AndroidKeyStore").apply{load(null);deleteEntry(ALIAS)}}catch(_:Exception){}}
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
 data class Descriptor(val values:FloatArray,val light:Float)
 fun descriptor(frame:LumaFrame,face:Face):Descriptor?{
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
  // Same local mean as v1.4, computed with a summed-area table.
  val integral=FloatArray(25*25)
  for(y in 0..23){var row=0f;for(x in 0..23){row+=a[y*24+x];integral[(y+1)*25+x+1]=integral[y*25+x+1]+row}}
  val out=FloatArray(a.size)
  for(y in 0..23)for(x in 0..23){
   val x0=max(0,x-2);val x1=min(24,x+3);val y0=max(0,y-2);val y1=min(24,y+3)
   val sum=integral[y1*25+x1]-integral[y0*25+x1]-integral[y1*25+x0]+integral[y0*25+x0]
   val n=(x1-x0)*(y1-y0);val k=y*24+x
   out[k]=.75f*(a[k]-mean)+.25f*(a[k]-sum/n)
  }
  val norm=sqrt(out.sumOf{(it*it).toDouble()}.toFloat());if(norm<1f)return null
  for(i in out.indices)out[i]/=norm
  return Descriptor(out,mean)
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
  setContent{GlassTheme{ManageSamples()}}
 }
 @Composable private fun ManageSamples(){
  var samples by remember{mutableStateOf<List<FaceSample>?>(null)}
  var group by remember{mutableStateOf<CaptureGroup?>(null)}
  var replace by remember{mutableStateOf(false)}
  var error by remember{mutableStateOf("")}
  var saving by remember{mutableStateOf(false)}
  var expanded by remember{mutableStateOf<CaptureGroup?>(null)}
  var pendingDelete by remember{mutableStateOf<Int?>(null)}
  val scope=rememberCoroutineScope()
  LaunchedEffect(Unit){samples=withContext(Dispatchers.IO){FaceStore.load(this@EnrollmentActivity)}?:emptyList()}
  fun persist(next:List<FaceSample>){
   saving=true;error=""
   scope.launch{
    val ok=withContext(Dispatchers.IO){try{FaceStore.save(this@EnrollmentActivity,next);true}catch(_:Exception){false}}
    saving=false
    if(ok){samples=next;group=null;pendingDelete=null}else{error="Could not save samples. Your previous profile was retained.";group=null;pendingDelete=null}
   }
  }
  val old=samples
  val active=group
  Column(Modifier.fillMaxWidth().padding(20.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
   Text("Face enrollment",style=MaterialTheme.typography.headlineSmall)
   Text("Experimental local face matching. Enroll only your own face. No photos saved; use PIN for privacy.")
   if(old==null){LinearProgressIndicator(Modifier.fillMaxWidth());Text("Loading face profile…")}
   else if(saving){LinearProgressIndicator(Modifier.fillMaxWidth());Text("Saving encrypted samples…")}
   else if(active!=null){
    val existing=old.count{it.group==active}
    val target=if(replace)FaceSamples.PER_GROUP else FaceSamples.PER_GROUP-existing
    GlassCard{
     Text(active.title,style=MaterialTheme.typography.titleLarge)
     Text(active.instruction)
     if(active==CaptureGroup.DIM||active==CaptureGroup.BRIGHT)Text("Lighting labels are chosen by you; camera exposure may compensate for room brightness.",style=MaterialTheme.typography.bodySmall)
     ScanGlyph(true,false)
     key(active,replace){
      FaceScanner(enroll=true,templates=emptyList(),captureGroup=active,captureCount=target,onDone={new->
       val next=if(replace)FaceSamples.replaceGroup(old,active,new) else FaceSamples.appendGroup(old,active,new)
       persist(next)
      },onError={error=it;group=null},onCancel={group=null})
     }
    }
   }else{
    GlassCard{
     Text("${old.size} / ${FaceSamples.MAX} samples",style=MaterialTheme.typography.titleLarge)
     LinearProgressIndicator(progress={old.size.toFloat()/FaceSamples.MAX},modifier=Modifier.fillMaxWidth())
     Text("Add groups over time. A group replacement never deletes the other groups. At least two samples are needed for camera unlock.")
    }
    if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
    CaptureGroup.entries.forEach{g->
     val rows=old.withIndex().filter{it.value.group==g}
     val n=rows.size
     GlassCard{
      Text(g.title,style=MaterialTheme.typography.titleMedium)
      Text("$n / 5 samples · ${g.instruction}",style=MaterialTheme.typography.bodySmall)
      Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
       if(n<5)Button(onClick={error="";replace=false;group=g}){Text(if(n==0)"Enroll" else "Add samples")}
       if(n>0)OutlinedButton(onClick={error="";replace=true;group=g}){Text("Replace group")}
      }
      if(n>0){
       TextButton(onClick={expanded=if(expanded==g)null else g}){Text(if(expanded==g)"Hide samples" else "Manage samples")}
       if(expanded==g)rows.forEachIndexed{i,row->
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
         Text("Sample ${i+1}",modifier=Modifier.padding(top=12.dp))
         TextButton(onClick={pendingDelete=row.index}){Text("Remove")}
        }
       }
      }
     }
    }
    Button(onClick={finish()},modifier=Modifier.fillMaxWidth()){Text("Done")}
   }
  }
  val remove=pendingDelete
  if(remove!=null&&old!=null&&!saving)AlertDialog(onDismissRequest={pendingDelete=null},title={Text("Remove this sample?")},
   text={Text("The other face samples will be kept.")},confirmButton={TextButton(onClick={persist(old.filterIndexed{i,_->i!=remove})}){Text("Remove")}},
   dismissButton={TextButton(onClick={pendingDelete=null}){Text("Cancel")}})
 }
}
data class ScanReport(val summary:String="No scan in this app session.")
object ScanDiagnostics{
 private val mutable=MutableStateFlow(ScanReport())
 val report=mutable.asStateFlow()
 fun update(text:String){mutable.value=ScanReport(text)}
}
private object ScanWorker{
 // Shared single worker remains idle between scans. It never opens a camera.
 val executor=Executors.newSingleThreadExecutor()
}
@androidx.annotation.OptIn(androidx.camera.core.ExperimentalGetImage::class)
@Composable internal fun FaceScanner(enroll:Boolean,templates:List<FaceSample>,onDone:(List<FaceSample>)->Unit,onError:(String)->Unit,onCancel:()->Unit,captureGroup:CaptureGroup=CaptureGroup.FRONT,captureCount:Int=5){
 val context=LocalContext.current
 val activity=context as ComponentActivity
 var permission by remember{mutableStateOf(ContextCompat.checkSelfPermission(context,Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED)}
 val request=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){permission=it}
 var status by remember{mutableStateOf("Starting front camera…")}
 var count by remember{mutableIntStateOf(0)}
 val latestDone by rememberUpdatedState(onDone)
 val latestError by rememberUpdatedState(onError)
 if(!permission){
  Text("Camera access is needed only for visible face scanning. No camera frames are saved or sent.")
  Button(onClick={request.launch(Manifest.permission.CAMERA)}){Text("Allow camera")}
  TextButton(onClick=onCancel){Text("Cancel / use PIN")}
  return
 }
 Text("Front camera · on-device",style=MaterialTheme.typography.labelMedium)
 Text(status,style=MaterialTheme.typography.bodyMedium)
 if(enroll)LinearProgressIndicator(progress={count.toFloat()/captureCount.coerceAtLeast(1)},modifier=Modifier.fillMaxWidth())
 TextButton(onClick=onCancel){Text(if(enroll)"Cancel" else "Use PIN instead")}
 DisposableEffect(activity){
  val executor=ScanWorker.executor
  val main=ContextCompat.getMainExecutor(context)
  val handler=android.os.Handler(android.os.Looper.getMainLooper())
  fun detector(mode:Int)=FaceDetection.getClient(FaceDetectorOptions.Builder()
   .setPerformanceMode(mode).setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
   .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL).enableTracking().build())
  val fast=detector(if(enroll)FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE else FaceDetectorOptions.PERFORMANCE_MODE_FAST)
  var accurate:com.google.mlkit.vision.face.FaceDetector?=null
  var useAccurate=enroll
  val future=ProcessCameraProvider.getInstance(context)
  var provider:ProcessCameraProvider?=null
  val disposed=AtomicBoolean(false);val completed=AtomicBoolean(false)
  val started=SystemClock.elapsedRealtime()
  var firstFrame=0L;var firstFace=0L;var frames=0;var unusable=0
  var lastSample=0L;var tracked:Int?=null;var openSeen=false;var closedSeen=false;var blinkAt=0L;var good=0
  val samples=mutableListOf<FaceSample>()
  fun resetBlink(){tracked=null;openSeen=false;closedSeen=false;blinkAt=0;good=0}
  fun report(reason:String){
   val now=SystemClock.elapsedRealtime()
   val camera=if(firstFrame==0L)"no frame" else "${firstFrame-started} ms"
   val face=if(firstFace==0L)"not detected" else "${firstFace-started} ms"
   ScanDiagnostics.update("$reason · camera $camera · first face $face · total ${now-started} ms · $frames frames")
  }
  fun ui(text:String){main.execute{if(!disposed.get()&&!completed.get()&&status!=text)status=text}}
  fun improveDetector(){
   if(enroll||useAccurate||unusable<6)return
   // A second detection mode can recover missing landmarks without changing match thresholds.
   accurate=detector(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
   useAccurate=true;unusable=0;resetBlink()
   ui("Refining face detection · look straight ahead")
  }
  val timeout=Runnable{
   if(!disposed.get()&&completed.compareAndSet(false,true)){
    executor.execute{report("Timed out")}
    latestError("Scan timed out. Use PIN or retry.")
   }
  }
  handler.postDelayed(timeout,if(enroll)45_000L else 14_000L)
  val analysis=ImageAnalysis.Builder().setTargetResolution(android.util.Size(640,480))
   .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
  analysis.setAnalyzer(executor){image->
   if(disposed.get()||completed.get()){image.close();return@setAnalyzer}
   try{
    val media=image.image
    if(media==null){image.close();return@setAnalyzer}
    val frame=LumaFrame(image)
    if(firstFrame==0L){firstFrame=SystemClock.elapsedRealtime();ui("Look straight at the camera")}
    frames++
    val activeDetector=if(useAccurate&&!enroll)accurate?:fast else fast
    activeDetector.process(InputImage.fromMediaImage(media,image.imageInfo.rotationDegrees))
     .addOnCompleteListener(executor){task->
      try{
       if(disposed.get()||completed.get())return@addOnCompleteListener
       if(!task.isSuccessful){unusable++;improveDetector();ui("Face detection unavailable · try PIN");return@addOnCompleteListener}
       val face=task.result.singleOrNull()
       if(face!=null&&firstFace==0L)firstFace=SystemClock.elapsedRealtime()
       if(face==null||abs(face.headEulerAngleY)>18||abs(face.headEulerAngleZ)>18||abs(face.headEulerAngleX)>20){
        resetBlink();unusable++;improveDetector();ui("Look straight at the camera · one face");return@addOnCompleteListener
       }
       if(enroll&&!FaceSamples.poseAllowed(captureGroup,face.headEulerAngleY)){ui("Adjust your head angle · "+captureGroup.instruction);return@addOnCompleteListener}
       if(tracked!=null&&face.trackingId!=tracked)resetBlink()
       tracked=face.trackingId
       val l=face.leftEyeOpenProbability;val r=face.rightEyeOpenProbability
       val now=SystemClock.elapsedRealtime()
       if(l==null||r==null){good=0;unusable++;improveDetector();ui("Hold your face in even light");return@addOnCompleteListener}
       if(l>.7f&&r>.7f){if(openSeen&&closedSeen){blinkAt=now;closedSeen=false};openSeen=true}
       else if(openSeen&&l<.35f&&r<.35f)closedSeen=true
       if(!enroll&&(blinkAt==0L||now-blinkAt>3500)){
        good=0;ui(if(closedSeen)"Open your eyes" else "Blink once, then look straight ahead")
        // Missing eye landmarks are distinct from merely waiting for a blink.
        if(face.getLandmark(FaceLandmark.LEFT_EYE)==null||face.getLandmark(FaceLandmark.RIGHT_EYE)==null){unusable++;improveDetector()}
        return@addOnCompleteListener
       }
       if(l<.65f||r<.65f){good=0;return@addOnCompleteListener}
       val d=try{FaceMath.descriptor(frame,face)}catch(_:Exception){null}
       if(d==null){good=0;unusable++;improveDetector();ui("Move a little closer into even lighting");return@addOnCompleteListener}
       if(enroll){
        if(now-lastSample>850&&l>.7f&&r>.7f){
         samples.add(FaceSample(captureGroup,face.headEulerAngleY,d.light,d.values));lastSample=now;val n=samples.size
         main.execute{if(!disposed.get()){count=n;status="Captured $n/$captureCount · hold the requested angle"}}
         if(n==captureCount&&completed.compareAndSet(false,true)){
          val result=samples.toList();report("Enrollment samples captured")
          main.execute{if(!disposed.get())latestDone(result)}
         }
        }
       }else{
        val candidates=FaceSamples.candidates(templates,face.headEulerAngleY,d.light)
        val scores=candidates.map{FaceMath.similarity(it.values,d.values)}.sortedDescending()
        if(scores.size>=2&&scores[0]>=.86f&&scores[1]>=.80f){
         unusable=0;good++;ui("Checking local face template…")
         if(good>=3&&completed.compareAndSet(false,true)){
          report("Face match")
          main.execute{if(!disposed.get())latestDone(emptyList())}
         }
        }else{
         good=0;unusable++;improveDetector();ui("Face not matched · steady lighting or PIN")
        }
       }
      }catch(_:Exception){ui("Frame could not be analyzed · use PIN or retry")}
      finally{image.close()}
     }
   }catch(_:Exception){image.close();ui("Camera frame unavailable · use PIN or retry")}
  }
  future.addListener({
   if(!disposed.get()&&!completed.get())try{
    provider=future.get()
    // No preview surface and no camera binding outside this visible screen.
    provider!!.bindToLifecycle(activity,CameraSelector.DEFAULT_FRONT_CAMERA,analysis)
   }catch(_:Exception){
    if(completed.compareAndSet(false,true)){executor.execute{report("Camera unavailable")};latestError("Front camera unavailable. Use PIN.")}
   }
  },main)
  onDispose{
   disposed.set(true);handler.removeCallbacks(timeout);analysis.clearAnalyzer()
   try{provider?.unbind(analysis)}catch(_:Exception){}
   executor.execute{
    if(!completed.get())report("Scan cancelled")
    fast.close();accurate?.close()
   }
  }
 }
}
