package com.glassgate.app
import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.*
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class MonitorStatus(val connected:Boolean=false,val detail:String="Not connected · enable in Android accessibility settings")
class ForegroundMonitor:AccessibilityService(){
 companion object{
  private val state=MutableStateFlow(MonitorStatus())
  val status=state.asStateFlow()
  @Volatile private var live:ForegroundMonitor?=null
  fun gateShown(pkg:String){live?.acknowledge(pkg)}
 }
 private val handler=Handler(Looper.getMainLooper())
 private var registered=false
 private var requested=""
 private var requestedAt=0L
 private var lastTarget=""
 private var previous=""
 private var acknowledged=false
 private fun report(detail:String){state.value=MonitorStatus(true,detail)}
 private val screen=object:BroadcastReceiver(){override fun onReceive(c:Context,i:Intent){
  Sessions.clear();requested="";lastTarget="";previous="";report("Connected · sessions cleared")
 }}
 override fun onServiceConnected(){
  super.onServiceConnected();live=this
  if(!registered){registerReceiver(screen,IntentFilter(Intent.ACTION_SCREEN_OFF),Context.RECEIVER_NOT_EXPORTED);registered=true}
  report("Connected · waiting for a selected app")
 }
 private fun acknowledge(pkg:String){
  if(requested==pkg){acknowledged=true;requested="";report("Connected · automatic gate opened")}
 }
 override fun onAccessibilityEvent(event:AccessibilityEvent?){
  if(event?.eventType!=AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)return
  val pkg=event.packageName?.toString()?:return
  val cls=event.className?.toString().orEmpty()
  if(pkg==packageName&&(GateActivity.visible||cls==GateActivity::class.java.name))return
  val ime=android.provider.Settings.Secure.getString(contentResolver,android.provider.Settings.Secure.DEFAULT_INPUT_METHOD)?.substringBefore('/')
  if(pkg=="com.android.systemui"||pkg==ime)return
  if(pkg!=previous){previous=pkg;lastTarget=""}
  Sessions.observe(pkg){Vault.interval(this,it)}
  if(pkg==packageName)return
  if(!Vault.enabled(this)){report("Connected · automatic gate is switched off");return}
  if(pkg !in Vault.selected(this))return
  if(!Vault.eligible(this,pkg)){report("Selected app unavailable or excluded");return}
  if(getSystemService(KeyguardManager::class.java).isKeyguardLocked||!getSystemService(PowerManager::class.java).isInteractive)return
  if(Sessions.valid(pkg)){report("Connected · selected app session is unlocked");return}
  if(GateActivity.visible||lastTarget==pkg)return
  if(requested.isNotEmpty()&&SystemClock.elapsedRealtime()-requestedAt<2500)return
  lastTarget=pkg;requested=pkg;requestedAt=SystemClock.elapsedRealtime();acknowledged=false
  report("Selected app detected · requesting gate")
  try{
   startActivity(Intent(this,GateActivity::class.java).putExtra("pkg",pkg).putExtra("launch",true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
   val started=requestedAt
   handler.postDelayed({
    if(requestedAt==started&&!acknowledged&&requested==pkg){
     requested="";report("Selected app detected, but Android did not show the gate. Manual launch remains available.")
    }
   },2500)
  }catch(_:Exception){requested="";report("Android declined automatic opening. Manual launch remains available.")}
 }
 override fun onInterrupt(){Sessions.clear();requested="";lastTarget="";report("Monitor interrupted · sessions cleared")}
 private fun disconnect(){
  handler.removeCallbacksAndMessages(null)
  if(registered){unregisterReceiver(screen);registered=false}
  Sessions.clear()
  if(live===this){live=null;state.value=MonitorStatus()}
 }
 override fun onUnbind(intent:Intent?):Boolean{disconnect();return super.onUnbind(intent)}
 override fun onDestroy(){disconnect();super.onDestroy()}
}
