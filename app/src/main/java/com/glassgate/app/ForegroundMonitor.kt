package com.glassgate.app
import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.*
import android.os.PowerManager
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent

class ForegroundMonitor:AccessibilityService(){
 private var previous=""
 private var lastGate=0L
 private var registered=false
 private val screen=object:BroadcastReceiver(){override fun onReceive(c:Context,i:Intent){Sessions.clear();previous=""}}
 override fun onServiceConnected(){
  super.onServiceConnected()
  if(!registered){registerReceiver(screen,IntentFilter(Intent.ACTION_SCREEN_OFF),Context.RECEIVER_NOT_EXPORTED);registered=true}
 }
 override fun onAccessibilityEvent(event:AccessibilityEvent?){
  if(event?.eventType!=AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)return
  val pkg=event.packageName?.toString()?:return
  if(pkg==packageName)return
  if(pkg!=previous){Sessions.leave(previous);previous=pkg}
  if(!Vault.enabled(this)||pkg !in Vault.selected(this)||!Vault.eligible(this,pkg))return
  if(getSystemService(KeyguardManager::class.java).isKeyguardLocked||!getSystemService(PowerManager::class.java).isInteractive||Sessions.valid(pkg))return
  if(GateActivity.visible||SystemClock.elapsedRealtime()-lastGate<1500)return
  lastGate=SystemClock.elapsedRealtime()
  try{startActivity(Intent(this,GateActivity::class.java).putExtra("pkg",pkg).putExtra("launch",false).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))}
  catch(_:Exception){}
 }
 override fun onInterrupt(){Sessions.clear()}
 override fun onDestroy(){if(registered)unregisterReceiver(screen);Sessions.clear();super.onDestroy()}
}
