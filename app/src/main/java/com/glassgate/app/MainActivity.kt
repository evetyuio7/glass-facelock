package com.glassgate.app
import android.app.KeyguardManager
import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Bundle
import android.os.CancellationSignal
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
@Composable private fun GlassTheme(content:@Composable ()->Unit){
 MaterialTheme(colorScheme=scheme){
  Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(Color(0xFF394B72),ink),radius=1100f)),contentAlignment=Alignment.Center){content()}
 }
}
@Composable private fun GlassCard(content:@Composable ColumnScope.()->Unit){
 val shape=RoundedCornerShape(28.dp)
 Column(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color(0x35C0DEFF),Color(0x101D3350))),shape).border(1.dp,Color(0x55D1E9FF),shape).padding(20.dp),verticalArrangement=Arrangement.spacedBy(12.dp),content=content)
}
@Composable private fun PinField(label:String,value:String,change:(String)->Unit){
 OutlinedTextField(value,{change(it.filter{c->c in '0'..'9'}.take(12))},label={Text(label)},singleLine=true,visualTransformation=PasswordVisualTransformation(),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.NumberPassword),modifier=Modifier.fillMaxWidth())
}
class MainActivity:ComponentActivity(){
 override fun onCreate(savedInstanceState:Bundle?){
  super.onCreate(savedInstanceState);window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
  setContent{GlassTheme{Setup()}}
 }
 @Composable private fun Setup(){
  var apps by remember{mutableStateOf(emptyList<AppEntry>())}
  var selected by remember{mutableStateOf(Vault.selected(this))}
  var enabled by remember{mutableStateOf(Vault.enabled(this))}
  var hasPin by remember{mutableStateOf(Vault.hasPin(this))}
  var editing by remember{mutableStateOf(false)}
  var old by remember{mutableStateOf("")};var pin by remember{mutableStateOf("")};var again by remember{mutableStateOf("")}
  var status by remember{mutableStateOf("")};var busy by remember{mutableStateOf(false)}
  val scope=rememberCoroutineScope()
  LaunchedEffect(Unit){apps=withContext(Dispatchers.IO){Vault.apps(this@MainActivity)}}
  LazyColumn(Modifier.fillMaxSize().padding(horizontal=18.dp),contentPadding=PaddingValues(vertical=24.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
   item{Text("GlassFaceLock",style=MaterialTheme.typography.headlineLarge,fontWeight=FontWeight.Bold);Text("Personal app convenience gate",color=ice)}
   item{
    GlassCard{
     Text("Authentication",fontWeight=FontWeight.Bold)
     Text("Android verifies enrolled biometrics. Face unlock works only if your device exposes it to apps. No camera images are collected.")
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
     if(status.isNotEmpty())Text(status,color=ice)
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
   item{Text("Selected apps · ${selected.size}",style=MaterialTheme.typography.titleLarge)}
   items(apps,key={it.pkg}){a->
    GlassCard{
     Row(verticalAlignment=Alignment.CenterVertically){
      Column(Modifier.weight(1f)){Text(a.label,fontWeight=FontWeight.Medium);Text(a.pkg,style=MaterialTheme.typography.bodySmall)}
      Switch(a.pkg in selected,{Vault.select(this@MainActivity,a.pkg,it);selected=Vault.selected(this@MainActivity)},enabled=hasPin)
     }
     TextButton(enabled=hasPin&&a.pkg in selected,onClick={startActivity(Intent(this@MainActivity,GateActivity::class.java).putExtra("pkg",a.pkg).putExtra("launch",true))}){Text("Open with GlassFaceLock")}
    }
   }
   item{Text("Convenience only. Android remains in control. No internet, camera, overlay, notification or storage permission.",style=MaterialTheme.typography.bodySmall)}
  }
 }
}
class GateActivity:ComponentActivity(){
 companion object{@Volatile var visible=false}
 private var signal:CancellationSignal?=null
 private var pkg="";private var launchAfter=false;private var passed=false
 private var waiting by mutableStateOf(false)
 private var message by mutableStateOf("Choose biometric unlock or your PIN.")
 private var failures by mutableIntStateOf(0)
 private var success by mutableStateOf(false)
 override fun onCreate(savedInstanceState:Bundle?){
  super.onCreate(savedInstanceState);window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
  pkg=intent.getStringExtra("pkg").orEmpty();launchAfter=intent.getBooleanExtra("launch",false)
  if(!Vault.hasPin(this)||pkg !in Vault.selected(this)||!Vault.eligible(this,pkg)){finish();return}
  setContent{GlassTheme{Gate()}}
 }
 override fun onResume(){super.onResume();visible=true}
 override fun onPause(){visible=false;super.onPause()}
 override fun onDestroy(){signal?.cancel();visible=false;super.onDestroy()}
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
  if(passed||isFinishing||getSystemService(KeyguardManager::class.java).isKeyguardLocked)return
  passed=true;success=true;message="Unlocked";Sessions.grant(pkg)
 }
 private fun complete(){
  if(launchAfter)try{packageManager.getLaunchIntentForPackage(pkg)?.let{startActivity(it)}}catch(_:Exception){}
  finish()
 }
 @Composable private fun Gate(){
  var pin by remember{mutableStateOf("")};var busy by remember{mutableStateOf(false)}
  var seconds by remember{mutableLongStateOf(Vault.waitSeconds(this))}
  val scope=rememberCoroutineScope()
  val label=remember(pkg){try{packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg,0)).toString()}catch(_:Exception){"Selected app"}}
  LaunchedEffect(Unit){while(true){seconds=Vault.waitSeconds(this@GateActivity);delay(1000)}}
  LaunchedEffect(success){if(success){delay(280);complete()}}
  Column(Modifier.fillMaxWidth().padding(24.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
   Text("GlassFaceLock",color=ice,style=MaterialTheme.typography.titleMedium)
   GlassCard{
    ScanGlyph(waiting,success)
    Text(if(success)"Unlocked" else "Unlock $label",style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.Bold)
    Text(message)
    if(!success){
     Button(enabled=!waiting&&!busy&&failures<3,onClick={authenticate()},modifier=Modifier.fillMaxWidth()){Text(if(waiting)"Authenticating…" else "Use Android biometric")}
     PinField("PIN",pin,{pin=it})
     if(seconds>0)Text("Try PIN again in $seconds seconds")
     Button(enabled=!waiting&&!busy&&seconds==0L&&Vault.validPin(pin),onClick={
      busy=true;val attempt=pin
      scope.launch{
       val ok=withContext(Dispatchers.Default){Vault.verify(this@GateActivity,attempt)}
       busy=false;pin="";if(ok)accept()else{message="PIN not accepted";seconds=Vault.waitSeconds(this@GateActivity)}
      }
     },modifier=Modifier.fillMaxWidth()){Text("Unlock")}
     TextButton(onClick={signal?.cancel();startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));finish()}){Text("Return to Home")}
    }
   }
  }
 }
}
@Composable private fun ScanGlyph(active:Boolean,done:Boolean){
 val transition=rememberInfiniteTransition(label="scan")
 val pulse by transition.animateFloat(initialValue=0f,targetValue=1f,animationSpec=infiniteRepeatable(tween(900),RepeatMode.Reverse),label="pulse")
 val morph by animateFloatAsState(if(done)1f else 0f,tween(250),label="success")
 Canvas(Modifier.fillMaxWidth().height(94.dp)){
  val cx=size.width/2;val cy=size.height/2;val r=size.height*.36f;val leg=r*.42f;val sw=3.dp.toPx()
  if(morph<1f){
   val col=ice.copy(alpha=(1f-morph)*(if(active).45f+.55f*pulse else .85f))
   for(sx in listOf(-1,1))for(sy in listOf(-1,1)){
    val x=cx+sx*r;val y=cy+sy*r
    drawLine(col,Offset(x,y),Offset(x-sx*leg,y),sw,StrokeCap.Round)
    drawLine(col,Offset(x,y),Offset(x,y-sy*leg),sw,StrokeCap.Round)
   }
   drawCircle(col,r*.075f,Offset(cx-r*.32f,cy-r*.18f));drawCircle(col,r*.075f,Offset(cx+r*.32f,cy-r*.18f))
   drawArc(col,15f,150f,false,topLeft=Offset(cx-r*.36f,cy-r*.07f),size=androidx.compose.ui.geometry.Size(r*.72f,r*.46f),style=androidx.compose.ui.graphics.drawscope.Stroke(sw,cap=StrokeCap.Round))
   if(active)drawLine(col.copy(alpha=.55f),Offset(cx-r*.8f,cy-r*.7f+1.4f*r*pulse),Offset(cx+r*.8f,cy-r*.7f+1.4f*r*pulse),sw)
  }
  if(morph>0f){
   val col=ice.copy(alpha=morph);drawLine(col,Offset(cx-r*.6f,cy),Offset(cx-r*.13f,cy+r*.42f),sw*1.5f,StrokeCap.Round)
   drawLine(col,Offset(cx-r*.13f,cy+r*.42f),Offset(cx+r*.67f,cy-r*.52f),sw*1.5f,StrokeCap.Round)
  }
 }
}
