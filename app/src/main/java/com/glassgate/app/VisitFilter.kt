package com.glassgate.app

/** Confirm changes only after a stable activity event. Returning to the current
 * app before confirmation cancels a transient departure. No window content. */
internal class VisitFilter {
 private var current=""
 private var candidate=""
 fun offer(pkg:String):Boolean {
  if(pkg==current){candidate="";return false}
  if(pkg==candidate)return false
  candidate=pkg
  return true
 }
 fun commit(pkg:String):Boolean {
  if(candidate!=pkg||pkg.isEmpty()||pkg==current)return false
  current=pkg;candidate="";return true
 }
 fun reset(){current="";candidate=""}
 fun dropCandidate(){candidate=""}
}
