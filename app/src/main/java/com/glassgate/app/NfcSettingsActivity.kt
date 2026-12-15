package com.glassgate.app

import android.content.Intent
import android.nfc.Tag
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class NfcSettingsActivity:ComponentActivity(){
 companion object{
  private var until=0L
  fun authorize(){until=SystemClock.elapsedRealtime()+20_000}
  private fun consume():Boolean{val ok=until>SystemClock.elapsedRealtime();until=0;return ok}
 }
 private lateinit var reader:NfcReader
 private var keys by mutableStateOf<List<NfcKey>>(emptyList())
 private var mode by mutableStateOf(NfcPolicy.OFF)
 private var ready by mutableStateOf(false)
 private var nfcOn by mutableStateOf(false)
 private var message by mutableStateOf("")
 private var busy by mutableStateOf(false)
 private var armed by mutableStateOf(false)
 private var name by mutableStateOf("")
 private var uidOnly by mutableStateOf(false)
 override fun onCreate(savedInstanceState:Bundle?){
  super.onCreate(savedInstanceState);window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
  if(!consume()){finish();return}
  reader=NfcReader(this)
  reload()
  setContent{GlassTheme{Screen()}}
 }
 private fun reload(){
  lifecycleScope.launch{
   try{keys=withContext(Dispatchers.IO){NfcKeys.list(this@NfcSettingsActivity)};mode=NfcKeys.mode(this@NfcSettingsActivity);ready=true}
   catch(_:Exception){message="Could not read encrypted key registry.";ready=false}
  }
 }
 override fun onResume(){super.onResume();if(::reader.isInitialized){nfcOn=reader.enabled;if(armed)startReader()}}
 override fun onPause(){if(::reader.isInitialized)reader.stop();super.onPause()}
 private fun startReader(){
  if(!reader.start(::onTag)){armed=false;message="NFC unavailable or switched off."}
 }
 private fun onTag(tag:Tag){
  if(!armed||busy||!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED))return
  armed=false;busy=true
  val label=name;val weak=uidOnly
  lifecycleScope.launch{
   try{
    val key=withContext(Dispatchers.IO){NfcKeys.enroll(this@NfcSettingsActivity,tag,label,weak)}
    message="Enrolled "+key.name;name="";uidOnly=false;reload()
   }catch(e:Exception){message=if(e is android.nfc.TagLostException||e is java.io.IOException)"Tag moved or read failed. Hold it still and retry." else e.message?.take(180)?:"Enrollment failed."}
   finally{busy=false;reader.stop()}
  }
 }
 private fun change(action:()->Unit){
  busy=true
  lifecycleScope.launch{
   try{withContext(Dispatchers.IO){action()};message="Saved";reload()}
   catch(_:Exception){message="Could not save key settings."}
   finally{busy=false}
  }
 }
 @Composable private fun Screen(){
  var rename by remember{mutableStateOf<NfcKey?>(null)}
  var editName by remember{mutableStateOf("")}
  var remove by remember{mutableStateOf<NfcKey?>(null)}
  Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
   Text("NFC Key",style=MaterialTheme.typography.headlineLarge)
   Text("Physical convenience key. Anyone holding or copying the tag may unlock selected apps. UID-only keys are especially weak. Keep face and PIN as your primary recovery options.")
   GlassCard{
    Text(if(!reader.available)"No NFC hardware" else if(nfcOn)"NFC is on" else "NFC is off")
    if(reader.available&&!nfcOn)OutlinedButton(onClick={try{startActivity(Intent(Settings.ACTION_NFC_SETTINGS))}catch(_:Exception){message="Open Android NFC settings manually."}}){Text("Turn on NFC")}
    Text("Unlock policy",style=MaterialTheme.typography.titleMedium)
    NfcPolicy.entries.forEach{p->
     Row(verticalAlignment=Alignment.CenterVertically){
      RadioButton(selected=mode==p,onClick={change{NfcKeys.setMode(this@NfcSettingsActivity,p)}},enabled=ready&&!busy&&!armed&&(p==NfcPolicy.OFF||keys.isNotEmpty()))
      Column{Text(p.title);Text(p.description,style=MaterialTheme.typography.bodySmall)}
     }
    }
    Text("PIN-only recovery is available in every mode. These are not certified multi-factor security modes.",style=MaterialTheme.typography.bodySmall)
   }
   GlassCard{
    Text("Enroll a tag",style=MaterialTheme.typography.titleMedium)
    OutlinedTextField(name,{name=it.take(40)},enabled=!busy&&!armed,label={Text("Key name")},singleLine=true,modifier=Modifier.fillMaxWidth())
    Row(verticalAlignment=Alignment.CenterVertically){
     Checkbox(checked=uidOnly,onCheckedChange={uidOnly=it},enabled=!busy&&!armed)
     Text("UID-only (read-only / unsupported tags)")
    }
    Text(if(uidOnly)"Warning: the UID can be cloned. No token is written and a tap cannot normally open settings from outside the app." else "Use your own dedicated blank NFC tag. A random token will be written. Unrelated NDEF records are not overwritten.",style=MaterialTheme.typography.bodySmall)
    if(armed){ScanGlyph(true,false);Text("Hold the tag against the phone until enrollment completes.");TextButton(onClick={armed=false;reader.stop();message="Cancelled"}){Text("Cancel")}}
    else Button(enabled=ready&&!busy&&nfcOn&&keys.size<32,onClick={armed=true;message="Waiting for tag";startReader()},modifier=Modifier.fillMaxWidth()){Text("Enroll NFC key")}
   }
   Text("Enrolled keys · ${keys.size}",style=MaterialTheme.typography.titleLarge)
   keys.forEach{k->
    GlassCard{
     Text(k.name,style=MaterialTheme.typography.titleMedium)
     Text(if(k.uidOnly)"UID-only · weak key" else "NDEF token + UID")
     Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
      OutlinedButton(enabled=!busy&&!armed,onClick={rename=k;editName=k.name}){Text("Rename")}
      TextButton(enabled=!busy&&!armed,onClick={remove=k}){Text("Delete")}
     }
    }
   }
   if(message.isNotEmpty())Text(message)
   Text("Writable key taps outside a gate can open the main app's Settings via Android NDEF dispatch. No background unlock. Android may ask which app to open.",style=MaterialTheme.typography.bodySmall)
   Button(enabled=!busy,onClick={finish()},modifier=Modifier.fillMaxWidth()){Text("Done")}
  }
  rename?.let{k->AlertDialog(onDismissRequest={rename=null},title={Text("Rename key")},text={OutlinedTextField(editName,{editName=it.take(40)},singleLine=true)},confirmButton={TextButton(enabled=editName.isNotBlank(),onClick={val n=editName;rename=null;change{NfcKeys.rename(this@NfcSettingsActivity,k.id,n)}}){Text("Save")}},dismissButton={TextButton(onClick={rename=null}){Text("Cancel")}})}
  remove?.let{k->AlertDialog(onDismissRequest={remove=null},title={Text("Delete "+k.name+"?")},text={Text("The tag will no longer unlock this app. Its physical NDEF data is not erased.")},confirmButton={TextButton(onClick={remove=null;change{NfcKeys.delete(this@NfcSettingsActivity,k.id)}}){Text("Delete")}},dismissButton={TextButton(onClick={remove=null}){Text("Cancel")}})}
 }
}
