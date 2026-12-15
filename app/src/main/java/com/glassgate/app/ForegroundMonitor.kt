package com.glassgate.app
import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.*
import android.content.pm.PackageManager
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
  fun isCurrentRequest(pkg:String,token:Long):Boolean=live?.let{it.requested==pkg&&it.requestedAt==token}==true
 }
 private val handler=Handler(Looper.getMainLooper())
 private var registered=false
 private var requested=""
 private var requestedAt=0L
 private var lastTarget=""
 private val visits=VisitFilter()
 private val activityCache=object:android.util.LruCache<String,Boolean>(192){}
 private var queued:Runnable?=null
 private fun cancelCandidate(){queued?.let{handler.removeCallbacks(it)};queued=null;visits.dropCandidate()}
 private var acknowledged=false
 private fun report(detail:String){state.value=MonitorStatus(true,detail)}
 private val screen=object:BroadcastReceiver(){override fun onReceive(c:Context,i:Intent){
  Sessions.clear();requested="";lastTarget="";cancelCandidate();visits.reset();report("Connected · sessions cleared")
 }}
 override fun onServiceConnected(){
  super.onServiceConnected();live=this
  if(!registered){registerReceiver(screen,IntentFilter(Intent.ACTION_SCREEN_OFF),Context.RECEIVER_NOT_EXPORTED);registered=true}
  report("Connected · waiting for a selected app")
 }
 private fun acknowledge(pkg:String){
  cancelCandidate();visits.reset()
  if(requested==pkg){acknowledged=true;requested="";report("Connected · automatic gate opened")}
 }
 private fun activityEvent(pkg:String,cls:String):Boolean {
  if(cls.isBlank())return false
  val name=if(cls.startsWith("."))pkg+cls else cls
  val key="$pkg/$name"
  activityCache.get(key)?.let{return it}
  val known=try {
   packageManager.getActivityInfo(ComponentName(pkg,name),PackageManager.ComponentInfoFlags.of(0L));true
  }catch(_:Exception){false}
  activityCache.put(key,known)
  return known
 }
 override fun onAccessibilityEvent(event:AccessibilityEvent?){
  if(event?.eventType!=AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)return
  val pkg=event.packageName?.toString()?:return
  val cls=event.className?.toString().orEmpty()
  // While our gate or Android permission/biometric UI is visible, no app
  // departures are inferred. A successful handoff releases this guard.
  if(GateActivity.visible)return
  if(pkg==packageName&&cls==GateActivity::class.java.name)return
  val ime=android.provider.Settings.Secure.getString(contentResolver,android.provider.Settings.Secure.DEFAULT_INPUT_METHOD)?.substringBefore('/')
  if(pkg=="com.android.systemui"||pkg==ime||!activityEvent(pkg,cls))return
  val changed=visits.offer(pkg)
  if(!changed)return
  queued?.let{handler.removeCallbacks(it)}
  val check=Runnable{
   queued=null
   if(!GateActivity.visible&&getSystemService(PowerManager::class.java).isInteractive&&
    !getSystemService(KeyguardManager::class.java).isKeyguardLocked&&visits.commit(pkg)){
    onConfirmedVisit(pkg)
   }else visits.dropCandidate()
  }
  queued=check;handler.postDelayed(check,280)
 }
 private fun onConfirmedVisit(pkg:String){
  lastTarget=""
  Sessions.observe(pkg){Vault.interval(this,it)}
  if(requested.isNotEmpty()&&requested!=pkg){requested="";acknowledged=false}
  if(pkg==packageName)return
  if(!Vault.enabled(this)){report("Connected · automatic gate is switched off");return}
  if(pkg !in Vault.selected(this))return
  if(!Vault.eligible(this,pkg)){report("Selected app unavailable or excluded");return}
  if(getSystemService(KeyguardManager::class.java).isKeyguardLocked||!getSystemService(PowerManager::class.java).isInteractive)return
  if(Sessions.valid(pkg)){report("Connected · selected app session is unlocked");return}
  if(GateActivity.visible||lastTarget==pkg)return
  if(requested.isNotEmpty()){requested="";acknowledged=false}
  lastTarget=pkg;requested=pkg;requestedAt=SystemClock.elapsedRealtime();acknowledged=false
  report("Selected app detected · requesting gate")
  try{
   startActivity(Intent(this,GateActivity::class.java).putExtra("pkg",pkg).putExtra("launch",true).putExtra("requestToken",requestedAt).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
   val started=requestedAt
   handler.postDelayed({
    if(requestedAt==started&&!acknowledged&&requested==pkg){
     requested="";report("Selected app detected, but Android did not show the gate. Manual launch remains available.")
    }
   },2500)
  }catch(_:Exception){requested="";report("Android declined automatic opening. Manual launch remains available.")}
 }
 override fun onInterrupt(){cancelCandidate();visits.reset();Sessions.clear();requested="";lastTarget="";report("Monitor interrupted · sessions cleared")}
 private fun disconnect(){
  handler.removeCallbacksAndMessages(null);visits.reset();activityCache.evictAll()
  if(registered){unregisterReceiver(screen);registered=false}
  Sessions.clear()
  if(live===this){live=null;state.value=MonitorStatus()}
 }
 override fun onUnbind(intent:Intent?):Boolean{disconnect();return super.onUnbind(intent)}
 override fun onDestroy(){disconnect();super.onDestroy()}
}
