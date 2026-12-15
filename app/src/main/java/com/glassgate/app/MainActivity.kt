package com.glassgate.app
import android.app.KeyguardManager
import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Bundle
import android.os.CancellationSignal
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.view.HapticFeedbackConstants
import androidx.lifecycle.lifecycleScope
import androidx.compose.ui.graphics.graphicsLayer
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalFocusManager
import java.util.function.Consumer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay

private val ink=Color(0xFF111A28)
private val ice=Color(0xFFB2DFFF)
private val scheme=darkColorScheme(primary=ice,onPrimary=ink,background=ink,surface=Color(0xFF202D43),onSurface=Color.White)
@Composable internal fun GlassTheme(translucent:Boolean=false,content:@Composable ()->Unit){
 MaterialTheme(colorScheme=scheme){
  Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
   if(translucent)listOf(Color(0x69374761),Color(0x99202C42),Color(0xBA101723))
   else listOf(Color(0xFF293950),Color(0xFF151E2C),Color(0xFF0D1420))
  )),contentAlignment=Alignment.Center){content()}
 }
}
@Composable internal fun GlassCard(content:@Composable ColumnScope.()->Unit){
 val shape=RoundedCornerShape(30.dp)
 Box(Modifier.fillMaxWidth().shadow(16.dp,shape,clip=false).clip(shape)
  .background(Brush.verticalGradient(listOf(Color(0x7AB5D2EF),Color(0x3C667E9D),Color(0x80314560))))
  .border(1.dp,Brush.linearGradient(listOf(Color(0xD4F3FAFF),Color(0x267E9DBC),Color(0x99C4E4FF))),shape)){
  Canvas(Modifier.matchParentSize()){
   val w=size.width;val h=size.height
   drawRoundRect(Brush.radialGradient(listOf(Color(0x50FFFFFF),Color.Transparent),Offset(w*.12f,0f),w*.85f),size=size,cornerRadius=androidx.compose.ui.geometry.CornerRadius(30.dp.toPx()))
   drawRoundRect(Brush.radialGradient(listOf(Color(0x253EAEFF),Color.Transparent),Offset(w*.92f,h),w*.64f),size=size,cornerRadius=androidx.compose.ui.geometry.CornerRadius(30.dp.toPx()))
  }
  Column(Modifier.fillMaxWidth().padding(18.dp),verticalArrangement=Arrangement.spacedBy(11.dp),content=content)
 }
}
@Composable internal fun PinField(label:String,value:String,change:(String)->Unit){
 OutlinedTextField(value,{change(it.filter{c->c in '0'..'9'}.take(12))},label={Text(label)},singleLine=true,visualTransformation=PasswordVisualTransformation(),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.NumberPassword),modifier=Modifier.fillMaxWidth())
}
class MainActivity:ComponentActivity(){
 private var nfcRoute by mutableIntStateOf(0)
 override fun onNewIntent(intent:Intent){super.onNewIntent(intent);setIntent(intent);if(intent.action==NfcAdapter.ACTION_NDEF_DISCOVERED)nfcRoute++}
 override fun onCreate(savedInstanceState:Bundle?){
  super.onCreate(savedInstanceState);window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
  // Initialize the camera provider only, without binding/opening a camera.
  if(androidx.core.content.ContextCompat.checkSelfPermission(this,android.Manifest.permission.CAMERA)==android.content.pm.PackageManager.PERMISSION_GRANTED){
   try{androidx.camera.lifecycle.ProcessCameraProvider.getInstance(applicationContext)}catch(_:Exception){}
  }
  if(intent.action==NfcAdapter.ACTION_NDEF_DISCOVERED)nfcRoute++
  setContent{GlassTheme{Startup()}}
 }
 @Composable private fun Startup(){
  var apps by remember{mutableStateOf<List<AppEntry>?>(null)}
  var failed by remember{mutableStateOf(false)}
  val version=remember{packageManager.getPackageInfo(packageName,0).versionName.orEmpty()}
  LaunchedEffect(Unit){
   try{apps=withContext(Dispatchers.IO){Vault.apps(this@MainActivity)}}catch(e:kotlinx.coroutines.CancellationException){throw e}catch(_:Exception){failed=true;apps=emptyList()}
  }
  val ready=apps
  if(ready==null){
   Column(Modifier.fillMaxWidth().padding(28.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(14.dp)){
    ScanGlyph(false,false)
    Text("GlassFaceLock",style=MaterialTheme.typography.headlineMedium,fontWeight=FontWeight.SemiBold)
    Text("Version "+version,color=ice)
    LinearProgressIndicator(modifier=Modifier.width(150.dp))
    Text("Loading your apps…",style=MaterialTheme.typography.bodySmall)
   }
  }else Setup(ready,version,failed)
 }
 @Composable private fun Setup(apps:List<AppEntry>,version:String,loadFailed:Boolean){
  var selected by remember{mutableStateOf(Vault.selected(this))}
  var enabled by remember{mutableStateOf(Vault.enabled(this))}
  var hasPin by remember{mutableStateOf(Vault.hasPin(this))}
  var editing by remember{mutableStateOf(false)}
  var old by remember{mutableStateOf("")};var pin by remember{mutableStateOf("")};var again by remember{mutableStateOf("")}
  var status by remember{mutableStateOf("")};var busy by remember{mutableStateOf(false)}
  var facePin by remember{mutableStateOf("")}
  val scope=rememberCoroutineScope()
  var tab by rememberSaveable{mutableStateOf(if(Vault.hasPin(this@MainActivity))0 else 1)}
  var query by rememberSaveable{mutableStateOf("")}
  var keyPin by remember{mutableStateOf("")}
  LaunchedEffect(nfcRoute){if(nfcRoute>0)tab=1}
  val monitor by ForegroundMonitor.status.collectAsState()
  val filtered=remember(apps,query,selected){apps.filter{it.label.contains(query.trim(),true)||it.pkg.contains(query.trim(),true)}.sortedWith(compareBy<AppEntry>{it.pkg !in selected}.thenBy{it.label.lowercase()})}
  val focus=LocalFocusManager.current
  val scanReport by ScanDiagnostics.report.collectAsState()
  LazyColumn(Modifier.fillMaxSize().padding(horizontal=18.dp),contentPadding=PaddingValues(vertical=24.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
   item{
    Text("GlassFaceLock",style=MaterialTheme.typography.headlineLarge,fontWeight=FontWeight.Bold)
    Text("Version "+version+" · Personal app convenience gate",color=ice)
    if(loadFailed)Text("App list could not load. Close and reopen to retry.",color=MaterialTheme.colorScheme.error)
    Spacer(Modifier.height(12.dp))
    GlassCard{
     Text(if(enabled&&monitor.connected)"Automatic gate enabled" else if(enabled)"Monitor not connected" else "Automatic gate off",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
     Text(monitor.detail,style=MaterialTheme.typography.bodySmall)
     if(!monitor.connected)TextButton(onClick={startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))}){Text("Accessibility settings")}
    }
    Spacer(Modifier.height(10.dp))
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
     if(tab==0)Button(onClick={tab=0},modifier=Modifier.weight(1f)){Text("Apps")}else OutlinedButton(onClick={tab=0},modifier=Modifier.weight(1f)){Text("Apps")}
     if(tab==1)Button(onClick={tab=1},modifier=Modifier.weight(1f)){Text("Settings")}else OutlinedButton(onClick={tab=1},modifier=Modifier.weight(1f)){Text("Settings")}
    }
   }
   if(tab==1){
   item{
    GlassCard{
     Text("NFC Key",style=MaterialTheme.typography.titleLarge)
     Text("Tap a physical key or scan your face. Manage enrolled keys and unlock policies with your PIN.")
     if(hasPin){
      PinField("PIN for NFC settings",keyPin,{keyPin=it})
      Button(enabled=!busy&&Vault.validPin(keyPin),onClick={busy=true;val attempt=keyPin;keyPin="";scope.launch{
       val ok=withContext(Dispatchers.Default){Vault.verify(this@MainActivity,attempt)};busy=false
       if(ok){NfcSettingsActivity.authorize();startActivity(Intent(this@MainActivity,NfcSettingsActivity::class.java))}else status="PIN not accepted"
      }}){Text("Manage NFC keys")}
     }else Text("Set up a PIN below first.")
    }
   }
   item{
    GlassCard{
     Text("Authentication",fontWeight=FontWeight.Bold)
     Text("Experimental camera face matching is separate from Android biometrics. It is only a convenience check and can accept the wrong person or a photograph. Use PIN for privacy.")
     if(!hasPin||editing){
      if(hasPin)PinField("Current PIN",old,{old=it})
      PinField("New PIN (6–12 digits)",pin,{pin=it});PinField("Confirm PIN",again,{again=it})
      Button(enabled=!busy&&Vault.validPin(pin)&&pin==again,onClick={
       busy=true;val next=pin;val prior=old;val existed=hasPin
       scope.launch{
        val ok=withContext(Dispatchers.Default){try{if(existed&&!Vault.verify(this@MainActivity,prior))false else{Vault.setPin(this@MainActivity,next);true}}catch(_:Exception){false}}
        busy=false;if(ok){hasPin=true;editing=false;old="";pin="";again="";status="PIN saved"}else status="PIN not changed. Check current PIN or try again later."
       }
      }){Text("Save PIN")}
      if(editing)TextButton(onClick={editing=false;old="";pin="";again=""}){Text("Cancel")}
     }else Button(onClick={editing=true}){Text("Change PIN")}
     OutlinedButton(onClick={try{startActivity(Intent(Settings.ACTION_BIOMETRIC_ENROLL))}catch(_:Exception){status="Open Android security settings to manage biometrics."}}){Text("Manage Android biometrics")}
     if(hasPin){
      PinField("PIN to enroll or remove face",facePin,{facePin=it})
      Button(enabled=!busy&&Vault.validPin(facePin),onClick={
       busy=true;val attempt=facePin;facePin=""
       scope.launch{val ok=withContext(Dispatchers.Default){Vault.verify(this@MainActivity,attempt)};busy=false
        if(ok){EnrollmentActivity.authorize();startActivity(Intent(this@MainActivity,EnrollmentActivity::class.java))}else status="PIN not accepted"}
      }){Text("Manage face samples")}
      Text("Add up to six capture conditions · 30 local samples.",style=MaterialTheme.typography.bodySmall)
      TextButton(enabled=!busy&&Vault.validPin(facePin),onClick={
       busy=true;val attempt=facePin;facePin=""
       scope.launch{val ok=withContext(Dispatchers.Default){Vault.verify(this@MainActivity,attempt)};busy=false
        if(ok){FaceStore.clear(this@MainActivity);Sessions.clear();status="Face template removed"}else status="PIN not accepted"}
      }){Text("Remove face template")}
     }
     if(status.isNotEmpty())Text(status,color=ice)
    }
   }
   item{
    GlassCard{
     Text("Last face scan",fontWeight=FontWeight.SemiBold)
     Text(scanReport.summary)
     Text("Local session diagnostics only. No images, face scores or history saved.",style=MaterialTheme.typography.bodySmall)
    }
   }
   item{
    GlassCard{
     Text("Optional foreground monitor",fontWeight=FontWeight.Bold)
     Text("Accessibility reads foreground package names only. It does not read messages, capture screens, perform gestures or block Back, Home, Recents or Settings. Android may restrict automatic opening.")
     OutlinedButton(onClick={startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))}){Text("Open accessibility settings")}
     Row(verticalAlignment=Alignment.CenterVertically){Text("Enable convenience gate",Modifier.weight(1f));Switch(enabled,{Vault.enable(this@MainActivity,it);enabled=Vault.enabled(this@MainActivity)},enabled=hasPin)}
     Text("Disable at any time. System and known safety-related apps are excluded.",style=MaterialTheme.typography.bodySmall)
    }
   }
   }else{
   item{
    Text("Your apps · ${selected.size} selected",style=MaterialTheme.typography.titleLarge)
    Spacer(Modifier.height(8.dp))
    OutlinedTextField(value=query,onValueChange={query=it},modifier=Modifier.fillMaxWidth(),singleLine=true,shape=RoundedCornerShape(24.dp),label={Text("Search apps")},placeholder={Text("Name or package")},trailingIcon={if(query.isNotEmpty())TextButton(onClick={query=""}){Text("Clear")}},keyboardOptions=KeyboardOptions(imeAction=ImeAction.Search),keyboardActions=KeyboardActions(onSearch={focus.clearFocus()}))
    Text("${filtered.size} matching apps",style=MaterialTheme.typography.bodySmall,color=ice)
    if(!hasPin)TextButton(onClick={tab=1}){Text("Set up a PIN first")}
   }
   if(filtered.isEmpty())item{Text("No matching eligible apps.")}
   items(filtered,key={it.pkg}){a->
    GlassCard{
     Row(verticalAlignment=Alignment.CenterVertically){
      Column(Modifier.weight(1f)){Text(a.label,fontWeight=FontWeight.Medium);Text(a.pkg,style=MaterialTheme.typography.bodySmall)}
      Switch(a.pkg in selected,{Vault.select(this@MainActivity,a.pkg,it);selected=Vault.selected(this@MainActivity)},enabled=hasPin)
     }
     if(a.pkg in selected){
      var seconds by remember(a.pkg){mutableIntStateOf(Vault.interval(this@MainActivity,a.pkg))}
      Text("Re-lock after leaving: "+if(seconds==0)"Immediately" else "$seconds seconds")
      Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
       listOf(0,15,30,60,300).forEach{n->FilterChip(selected=seconds==n,onClick={seconds=n;Vault.interval(this@MainActivity,a.pkg,n)},label={Text(if(n==0)"0s" else if(n==300)"5m" else "${n}s")})}
      }
     }
     TextButton(enabled=hasPin&&a.pkg in selected,onClick={startActivity(Intent(this@MainActivity,GateActivity::class.java).putExtra("pkg",a.pkg).putExtra("launch",true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))}){Text("Open with GlassFaceLock")}
    }
   }
   }
   item{Text("Convenience only. Android remains in control. Camera permission is optional and used only on visible enrollment or gate screens. No internet, overlay, notification or storage permission.",style=MaterialTheme.typography.bodySmall)}
  }
 }
}
class GateActivity:ComponentActivity(){
 companion object{@Volatile var visible=false}
 private var signal:CancellationSignal?=null
 private var pkg="";private var passed=false
 private var waiting by mutableStateOf(false)
 private var message by mutableStateOf("Use camera face check or PIN.")
 private var failures by mutableIntStateOf(0)
 private var success by mutableStateOf(false)
 private var scanning by mutableStateOf(false)
 private var cameraAttempts by mutableIntStateOf(0)
 private var glassBlur by mutableStateOf(false)
 private lateinit var nfcReader:NfcReader
 private var nfcMode by mutableStateOf(NfcPolicy.OFF)
 private var nfcReady by mutableStateOf(false)
 private var nfcSeen by mutableStateOf(false)
 private var faceSeen by mutableStateOf(false)
 private var nfcFails by mutableIntStateOf(0)
 private var forcePin by mutableStateOf(false)
 private var nfcBusy=false
 private var nfcEpoch=0
 private var nfcMessage by mutableStateOf("")
 private var lastTap=0L
 private val blurListener=Consumer<Boolean>{available->applyBlur(available)}
 private var blurRegistered=false
 private fun applyBlur(available:Boolean){
  glassBlur=available
  window.attributes=window.attributes.apply{
   blurBehindRadius=if(available)(34*resources.displayMetrics.density).toInt() else 0
   dimAmount=if(available).32f else .65f
  }
 }
 override fun onCreate(savedInstanceState:Bundle?){
  super.onCreate(savedInstanceState);window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
  pkg=intent.getStringExtra("pkg").orEmpty()
  val token=intent.getLongExtra("requestToken",-1L)
  if(token>=0L&&!ForegroundMonitor.isCurrentRequest(pkg,token)){finish();return}
  if(!Vault.hasPin(this)||pkg !in Vault.selected(this)||!Vault.eligible(this,pkg)){finish();return}
  nfcReader=NfcReader(this);nfcMode=NfcKeys.mode(this)
  window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND or WindowManager.LayoutParams.FLAG_DIM_BEHIND)
  window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
  setContent{GlassTheme(translucent=glassBlur){Gate()}}
 }
 override fun onStart(){
  super.onStart();visible=true
  try{val wm=getSystemService(WindowManager::class.java);applyBlur(wm.isCrossWindowBlurEnabled);wm.addCrossWindowBlurEnabledListener(mainExecutor,blurListener);blurRegistered=true}catch(_:Exception){applyBlur(false)}
 }
 override fun onStop(){
  if(blurRegistered){try{getSystemService(WindowManager::class.java).removeCrossWindowBlurEnabledListener(blurListener)}catch(_:Exception){};blurRegistered=false}
  visible=false;super.onStop()
  if(!passed&&!waiting&&!isFinishing)finish()
 }
 override fun onResume(){super.onResume();visible=true;ForegroundMonitor.gateShown(pkg);armNfc()}
 override fun onPause(){nfcEpoch++;if(::nfcReader.isInitialized)nfcReader.stop();nfcBusy=false;scanning=false;super.onPause()}
 override fun onDestroy(){if(::nfcReader.isInitialized)nfcReader.stop();signal?.cancel();visible=false;super.onDestroy()}
 private fun armNfc(){
  if(!::nfcReader.isInitialized||nfcMode==NfcPolicy.OFF||forcePin||passed||nfcSeen)return
  nfcReady=nfcReader.start(::onKeyTag)
  nfcMessage=if(nfcReady)"Tap an enrolled NFC key" else if(!nfcReader.available)"NFC hardware unavailable" else "NFC is off or unavailable"
 }
 private fun onKeyTag(tag:Tag){
  if(passed||forcePin||nfcSeen||nfcBusy||!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED))return
  val now=android.os.SystemClock.elapsedRealtime();if(now-lastTap<700)return;lastTap=now
  nfcBusy=true;val epoch=nfcEpoch
  lifecycleScope.launch{
   val result=withContext(Dispatchers.IO){NfcKeys.verify(this@GateActivity,tag)}
   if(epoch!=nfcEpoch||passed||isFinishing)return@launch
   nfcBusy=false
   when(result){
    NfcKeys.Result.MATCH->{
     nfcSeen=true;nfcReader.stop();nfcReady=false;nfcMessage="NFC key accepted"
     window.decorView.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
     if(NfcDecision.ready(nfcMode,faceSeen,true))accept()
     else if(nfcMode==NfcPolicy.NFC_AND_PIN){scanning=false;nfcMessage="Key accepted · enter PIN"}
     else nfcMessage="Key accepted · complete face scan"
    }
    NfcKeys.Result.WRONG->{
     nfcFails++;window.decorView.performHapticFeedback(HapticFeedbackConstants.REJECT)
     nfcMessage="Unknown NFC key · $nfcFails/3"
     if(nfcFails>=3){forcePin=true;scanning=false;nfcReader.stop();nfcReady=false;nfcMessage="Three unsuccessful tags · use PIN"}
    }
    NfcKeys.Result.RETRY->nfcMessage="Tag moved · hold it against the phone and retry"
    NfcKeys.Result.ERROR->nfcMessage="Could not verify key · use PIN"
   }
  }
 }
 private fun faceMatched(){
  scanning=false;if(passed||forcePin)return
  faceSeen=true
  if(NfcDecision.ready(nfcMode,true,nfcSeen))accept() else message="Face accepted · tap NFC key"
 }
 private fun authenticate(){
  if(waiting||passed||failures>=3)return
  val bm=getSystemService(BiometricManager::class.java)
  if(bm.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK)!=BiometricManager.BIOMETRIC_SUCCESS){message="No compatible enrolled biometric. Use PIN.";return}
  waiting=true;signal=CancellationSignal()
  try{
   BiometricPrompt.Builder(this).setTitle("Unlock with GlassFaceLock").setSubtitle("Authenticate using Android")
    .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK)
    .setNegativeButton("Use PIN",mainExecutor){_,_->waiting=false;message="Enter your PIN."}
    .build().authenticate(signal!!,mainExecutor,object:BiometricPrompt.AuthenticationCallback(){
     override fun onAuthenticationSucceeded(result:BiometricPrompt.AuthenticationResult?){waiting=false;accept()}
     override fun onAuthenticationFailed(){failures++;if(failures>=3){signal?.cancel();waiting=false;message="Use PIN after three unsuccessful attempts."}else message="Biometric not recognized."}
     override fun onAuthenticationError(code:Int,error:CharSequence?){waiting=false;if(!passed)message=if(failures>=3)"Use PIN after three unsuccessful attempts." else "Biometric unavailable or cancelled. Use PIN."}
    })
  }catch(_:Exception){waiting=false;message="Biometric unavailable. Use PIN."}
 }
 private fun accept(){
  scanning=false
  if(passed||isFinishing||!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)||getSystemService(KeyguardManager::class.java).isKeyguardLocked)return
  passed=true;success=true;message="Unlocked";nfcEpoch++;if(::nfcReader.isInitialized)nfcReader.stop();nfcReady=false;window.decorView.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
 }
 private fun complete(){
  if(!passed||isFinishing||getSystemService(KeyguardManager::class.java).isKeyguardLocked){finish();return}
  val target=packageManager.getLaunchIntentForPackage(pkg)
  if(target==null){passed=false;success=false;message="App is no longer available.";return}
  try{
   Sessions.beginHandoff(pkg)
   visible=false
   startActivity(target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
   finish()
  }catch(_:Exception){
   visible=true;Sessions.revoke(pkg);passed=false;success=false;message="Android could not open the app. Try again."
  }
 }
 @Composable private fun Gate(){
  var pin by remember{mutableStateOf("")};var busy by remember{mutableStateOf(false)}
  var seconds by remember{mutableLongStateOf(Vault.waitSeconds(this))}
  val scope=rememberCoroutineScope()
  val label=remember(pkg){try{packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg,0)).toString()}catch(_:Exception){"Selected app"}}
  LaunchedEffect(Unit){while(true){seconds=Vault.waitSeconds(this@GateActivity);delay(1000)}}
  LaunchedEffect(success){if(success){delay(180);complete()}}
  var enrolled by remember{mutableStateOf<List<FaceSample>?>(null)}
  var loadingTemplate by remember{mutableStateOf(true)}
  LaunchedEffect(Unit){
   val loaded=withContext(Dispatchers.IO){FaceStore.load(this@GateActivity)?.takeIf{it.size>=2}}
   enrolled=loaded;loadingTemplate=false
   if(!passed&&!forcePin&&NfcDecision.faceEnabled(nfcMode)&&loaded!=null&&androidx.core.content.ContextCompat.checkSelfPermission(this@GateActivity,android.Manifest.permission.CAMERA)==android.content.pm.PackageManager.PERMISSION_GRANTED){
    if(lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)){scanning=true;message="Front camera is checking your face."}
   }else if(loaded==null&&NfcDecision.faceEnabled(nfcMode))message="Enroll your face again for the new recognition model, or use PIN."
  }
  val shake=remember{Animatable(0f)}
  LaunchedEffect(nfcFails){if(nfcFails>0){for(x in listOf(8f,-8f,5f,-5f,0f))shake.animateTo(x,tween(55))}}
  Column(Modifier.fillMaxWidth().padding(24.dp).graphicsLayer{translationX=shake.value.dp.toPx()},verticalArrangement=Arrangement.spacedBy(14.dp)){
   Text("GlassFaceLock",color=ice,style=MaterialTheme.typography.titleMedium)
   GlassCard{
    ScanGlyph(waiting||scanning||loadingTemplate||nfcReady,success)
    Text(if(success)"Unlocked" else "Unlock $label",style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.Bold)
    if(loadingTemplate&&NfcDecision.faceEnabled(nfcMode))Text("Preparing face check…") else if(!scanning||success)Text(message)
    if(!success&&nfcMode!=NfcPolicy.OFF){
     Text(nfcMessage.ifBlank{"Tap your NFC key"},style=MaterialTheme.typography.bodyMedium,color=ice)
     if(!nfcReady&&!nfcSeen&&!forcePin&&::nfcReader.isInitialized&&nfcReader.available&&!nfcReader.enabled)TextButton(onClick={try{startActivity(Intent(Settings.ACTION_NFC_SETTINGS))}catch(_:Exception){nfcMessage="Open Android NFC settings manually."}}){Text("Turn on NFC")}
    }
    if(!success){
     if(scanning&&enrolled!=null){
      FaceScanner(enroll=false,templates=enrolled.orEmpty(),onDone={
       faceMatched()
      },onError={reason->
       scanning=false;cameraAttempts++;message=reason
      },onCancel={scanning=false;message="Enter PIN or retry camera."})
     }else if(!forcePin&&!faceSeen&&NfcDecision.faceEnabled(nfcMode)&&!loadingTemplate&&enrolled!=null&&cameraAttempts<3){
      OutlinedButton(onClick={scanning=true},modifier=Modifier.fillMaxWidth()){Text("Scan face (experimental)")}
     }
     if(!scanning&&(!loadingTemplate||forcePin||nfcMode==NfcPolicy.NFC_ONLY||nfcMode==NfcPolicy.NFC_AND_PIN)){
     Text(if(nfcMode==NfcPolicy.NFC_AND_PIN&&nfcSeen)"Complete with PIN" else "PIN recovery",style=MaterialTheme.typography.bodySmall)
     PinField("PIN",pin,{pin=it})
     if(seconds>0)Text("Try PIN again in $seconds seconds")
     Button(enabled=!scanning&&!waiting&&!busy&&seconds==0L&&Vault.validPin(pin),onClick={
      busy=true;val attempt=pin
      scope.launch{
       val ok=withContext(Dispatchers.Default){Vault.verify(this@GateActivity,attempt)}
       busy=false;pin="";if(ok)accept()else{message="PIN not accepted";seconds=Vault.waitSeconds(this@GateActivity)}
      }
     },modifier=Modifier.fillMaxWidth()){Text("Unlock")}
     }
     TextButton(onClick={signal?.cancel();scanning=false;startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));finish()}){Text("Return to Home")}
    }
   }
  }
 }
}
@Composable internal fun ScanGlyph(active:Boolean,done:Boolean){
 val spin=rememberInfiniteTransition(label="scan")
 val sweep by spin.animateFloat(0f,360f,infiniteRepeatable(tween(1450,easing=LinearEasing)),label="sweep")
 val pulse by spin.animateFloat(.96f,1.035f,infiniteRepeatable(tween(760,easing=FastOutSlowInEasing),RepeatMode.Reverse),label="breath")
 val morph by animateFloatAsState(if(done)1f else 0f,spring(dampingRatio=.72f,stiffness=440f),label="success")
 val m=morph.coerceIn(0f,1f)
 Canvas(Modifier.fillMaxWidth().height(132.dp)){
  val center=Offset(size.width/2,size.height/2)
  val r=size.height*.33f
  val sw=2.6.dp.toPx()
  val faceColor=Color(0xFFF4FAFF)
  drawCircle(Brush.radialGradient(listOf(Color(0x338BC8FF),Color.Transparent),center,r*1.75f),r*1.7f,center)
  scale(if(active&&!done)pulse else 1f, pivot=center){
   if(m<.99f){
    val col=faceColor.copy(alpha=1f-m)
    val leg=r*.34f
    for(sx in listOf(-1,1))for(sy in listOf(-1,1)){
     val x=center.x+sx*r;val y=center.y+sy*r;val bend=r*.16f
     val p=Path().apply{moveTo(x-sx*leg,y);lineTo(x-sx*bend,y);quadraticBezierTo(x,y,x,y-sy*bend);lineTo(x,y-sy*leg)}
     drawPath(p,col,style=Stroke(sw,cap=StrokeCap.Round))
    }
    drawLine(col,Offset(center.x-r*.34f,center.y-r*.35f),Offset(center.x-r*.34f,center.y-r*.17f),sw,StrokeCap.Round)
    drawLine(col,Offset(center.x+r*.34f,center.y-r*.35f),Offset(center.x+r*.34f,center.y-r*.17f),sw,StrokeCap.Round)
    val nose=Path().apply{moveTo(center.x+r*.025f,center.y-r*.33f);lineTo(center.x-r*.08f,center.y+r*.10f);quadraticBezierTo(center.x-r*.08f,center.y+r*.18f,center.x+r*.08f,center.y+r*.18f)}
    drawPath(nose,col,style=Stroke(sw*.8f,cap=StrokeCap.Round))
    val smile=Path().apply{moveTo(center.x-r*.42f,center.y+r*.28f);quadraticBezierTo(center.x,center.y+r*.72f,center.x+r*.42f,center.y+r*.28f)}
    drawPath(smile,col,style=Stroke(sw,cap=StrokeCap.Round))
    if(active){
     val radius=r*1.23f;val tl=Offset(center.x-radius,center.y-radius)
     drawCircle(Color(0x247DCCFF),radius,center,style=Stroke(sw*.65f))
     drawArc(Brush.sweepGradient(listOf(Color.Transparent,Color(0xFFB8ECFF),Color.Transparent),center),sweep,92f,false,tl,Size(radius*2,radius*2),style=Stroke(sw*1.4f,cap=StrokeCap.Round))
     drawArc(Color(0xFFC7F0FF),sweep+65f,24f,false,tl,Size(radius*2,radius*2),style=Stroke(sw,cap=StrokeCap.Round))
    }
   }
   if(m>0f){
    val col=Color(0xFFD0FFED).copy(alpha=m)
    drawCircle(col.copy(alpha=m*.12f),r*1.10f,center)
    drawCircle(col,r*1.08f,center,style=Stroke(sw))
    val a=Offset(center.x-r*.50f,center.y);val b=Offset(center.x-r*.12f,center.y+r*.38f);val c=Offset(center.x+r*.52f,center.y-r*.35f)
    val first=(m*2f).coerceIn(0f,1f);val second=(m*2f-1f).coerceIn(0f,1f)
    drawLine(col,a,Offset(a.x+(b.x-a.x)*first,a.y+(b.y-a.y)*first),sw*1.5f,StrokeCap.Round)
    if(second>0f)drawLine(col,b,Offset(b.x+(c.x-b.x)*second,b.y+(c.y-b.y)*second),sw*1.5f,StrokeCap.Round)
   }
  }
 }
}
