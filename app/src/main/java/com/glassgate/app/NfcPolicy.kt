package com.glassgate.app

/** PIN is a recovery path in every mode; combinations are not strict MFA. */
enum class NfcPolicy(val title:String,val description:String){
 OFF("Face only","NFC is disabled."),
 EITHER("Face or NFC","Scan your face or tap a key. First success unlocks."),
 NFC_ONLY("NFC only","Tap an enrolled key. PIN recovery is available."),
 FACE_AND_NFC("NFC + face","Both face and tag must succeed, or use PIN recovery."),
 NFC_AND_PIN("NFC + PIN","Tap a key and enter PIN, or use PIN recovery.")
}
internal object NfcDecision{
 fun faceEnabled(mode:NfcPolicy)=mode==NfcPolicy.OFF||mode==NfcPolicy.EITHER||mode==NfcPolicy.FACE_AND_NFC
 fun ready(mode:NfcPolicy,face:Boolean,tag:Boolean,pin:Boolean=false):Boolean=when(mode){
  NfcPolicy.OFF->face
  NfcPolicy.EITHER->face||tag
  NfcPolicy.NFC_ONLY->tag
  NfcPolicy.FACE_AND_NFC->face&&tag
  NfcPolicy.NFC_AND_PIN->tag&&pin
 }
}
