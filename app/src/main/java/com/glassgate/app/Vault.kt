package com.glassgate.app
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.SystemClock
import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

data class AppEntry(val label:String,val pkg:String)
object Vault {
 private const val ITERATIONS=210_000
 private fun prefs(c:Context)=c.getSharedPreferences("glassgate",Context.MODE_PRIVATE)
 fun hasPin(c:Context)=prefs(c).contains("hash")&&prefs(c).contains("salt")
 fun validPin(pin:String)=pin.length in 6..12&&pin.all{it in '0'..'9'}
 fun derive(pin:String,salt:ByteArray):ByteArray {
  val spec=PBEKeySpec(pin.toCharArray(),salt,ITERATIONS,256)
  return try{SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded}finally{spec.clearPassword()}
 }
 @Synchronized fun setPin(c:Context,pin:String){
  require(validPin(pin))
  val salt=ByteArray(16).also{SecureRandom().nextBytes(it)}
  check(prefs(c).edit().putString("salt",Base64.encodeToString(salt,Base64.NO_WRAP)).putString("hash",Base64.encodeToString(derive(pin,salt),Base64.NO_WRAP)).remove("failures").remove("until").commit())
  Sessions.clear()
 }
 fun waitSeconds(c:Context)=((prefs(c).getLong("until",0)-System.currentTimeMillis()).coerceAtLeast(0)+999)/1000
 @Synchronized fun verify(c:Context,pin:String):Boolean{
  if(!hasPin(c)||waitSeconds(c)>0||!validPin(pin))return false
  val p=prefs(c)
  val ok=try{MessageDigest.isEqual(Base64.decode(p.getString("hash",""),Base64.NO_WRAP),derive(pin,Base64.decode(p.getString("salt",""),Base64.NO_WRAP)))}catch(_:Exception){false}
  if(ok)p.edit().remove("failures").remove("until").commit()
  else{val n=p.getInt("failures",0)+1;p.edit().putInt("failures",n).putLong("until",if(n>=5)System.currentTimeMillis()+30_000 else 0).commit()}
  return ok
 }
 fun selected(c:Context)=prefs(c).getStringSet("selected",emptySet())!!.toSet()
 fun select(c:Context,pkg:String,v:Boolean){
  if(!eligible(c,pkg))return
  val s=selected(c).toMutableSet();if(v)s.add(pkg)else s.remove(pkg)
  prefs(c).edit().putStringSet("selected",s).apply();Sessions.clear()
 }
 fun interval(c:Context,pkg:String)=prefs(c).getInt("interval:"+pkg,30).coerceIn(0,600)
 fun interval(c:Context,pkg:String,seconds:Int){prefs(c).edit().putInt("interval:"+pkg,seconds.coerceIn(0,600)).apply();Sessions.clear()}
 fun enabled(c:Context)=prefs(c).getBoolean("enabled",false)
 fun enable(c:Context,v:Boolean){prefs(c).edit().putBoolean("enabled",v&&hasPin(c)).apply();Sessions.clear()}
 fun eligible(c:Context,pkg:String):Boolean{
  if(pkg==c.packageName||pkg.startsWith("com.android.")||pkg.startsWith("com.google.android.")||
    listOf("familylink","parental","devicepolicy","digitalwellbeing","security","guardian","safety","launcher","settings","emergency","dialer","phone").any{pkg.contains(it,true)})return false
  return try{
   val a=c.packageManager.getApplicationInfo(pkg,0)
   val label=c.packageManager.getApplicationLabel(a).toString()
   (a.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP))==0 &&
    listOf("parental","family link","safety","emergency","security","settings").none{label.contains(it,true)} &&
    c.packageManager.getLaunchIntentForPackage(pkg)!=null
  }catch(_:Exception){false}
 }
 fun apps(c:Context):List<AppEntry> = c.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),0)
  .mapNotNull{val pkg=it.activityInfo.packageName;if(eligible(c,pkg))AppEntry(it.loadLabel(c.packageManager).toString(),pkg)else null}
  .distinctBy{it.pkg}.sortedBy{it.label.lowercase()}
}
object Sessions{
 private val unlocked=mutableMapOf<String,Long?>()
 @Synchronized fun grant(pkg:String){unlocked[pkg]=null}
 @Synchronized fun valid(pkg:String):Boolean{
  if(!unlocked.containsKey(pkg))return false
  val expiry=unlocked[pkg]
  if(expiry!=null&&SystemClock.elapsedRealtime()>=expiry){unlocked.remove(pkg);return false}
  unlocked[pkg]=null;return true
 }
 @Synchronized fun leave(pkg:String,seconds:Int){if(unlocked.containsKey(pkg)&&unlocked[pkg]==null)unlocked[pkg]=SystemClock.elapsedRealtime()+seconds*1000L}
 @Synchronized fun clear(){unlocked.clear()}
}
