package com.glassgate.app

/** A grant is pending until the requested app is observed. Intermediate launcher
 * events must not count as leaving an app the user has not entered yet. */
internal class SessionState(private val now:()->Long) {
 private val grants=mutableMapOf<String,Long?>()
 private var foreground=""
 private var pending:String?=null
 private var deadline=0L
 @Synchronized fun beginHandoff(pkg:String){
  pending?.let{grants.remove(it)}
  pending=pkg
  deadline=now()+4_000
 }
 private fun expirePending(){
  if(pending!=null&&now()>=deadline){pending?.let{grants.remove(it)};pending=null}
 }
 @Synchronized fun observe(pkg:String,interval:(String)->Int){
  expirePending()
  val p=pending
  if(p!=null){
   if(pkg!=p)return
   if(foreground!=pkg)leave(foreground,interval(foreground))
   grants[pkg]=null;foreground=pkg;pending=null
   return
  }
  if(foreground!=pkg){leave(foreground,interval(foreground));foreground=pkg}
  if(grants.containsKey(pkg)){
   val expiry=grants[pkg]
   if(expiry!=null&&now()>=expiry)grants.remove(pkg) else grants[pkg]=null
  }
 }
 @Synchronized fun valid(pkg:String):Boolean{
  expirePending()
  if(pending==pkg)return true
  if(!grants.containsKey(pkg))return false
  val expiry=grants[pkg]
  if(expiry!=null&&now()>=expiry){grants.remove(pkg);return false}
  return true
 }
 private fun leave(pkg:String,seconds:Int){
  if(grants.containsKey(pkg)&&grants[pkg]==null)grants[pkg]=now()+seconds.coerceAtLeast(0)*1000L
 }
 @Synchronized fun revoke(pkg:String){grants.remove(pkg);if(pending==pkg)pending=null}
 @Synchronized fun clear(){grants.clear();pending=null;foreground="";deadline=0L}
}
