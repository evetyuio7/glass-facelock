package com.glassgate.app
import org.junit.Assert.*
import org.junit.Test
class NfcPolicyTest{
 @Test fun eitherAcceptsFirstSuccess(){
  assertTrue(NfcDecision.ready(NfcPolicy.EITHER,true,false))
  assertTrue(NfcDecision.ready(NfcPolicy.EITHER,false,true))
  assertFalse(NfcDecision.ready(NfcPolicy.EITHER,false,false))
 }
 @Test fun combinedModes(){
  assertFalse(NfcDecision.ready(NfcPolicy.FACE_AND_NFC,true,false))
  assertFalse(NfcDecision.ready(NfcPolicy.FACE_AND_NFC,false,true))
  assertTrue(NfcDecision.ready(NfcPolicy.FACE_AND_NFC,true,true))
  assertFalse(NfcDecision.ready(NfcPolicy.NFC_AND_PIN,false,true))
  assertTrue(NfcDecision.ready(NfcPolicy.NFC_AND_PIN,false,true,true))
 }
 @Test fun faceAndNfcOnlyModes(){
  assertFalse(NfcDecision.ready(NfcPolicy.OFF,false,true))
  assertTrue(NfcDecision.ready(NfcPolicy.OFF,true,false))
  assertFalse(NfcDecision.faceEnabled(NfcPolicy.NFC_ONLY))
  assertFalse(NfcDecision.ready(NfcPolicy.NFC_ONLY,true,false))
  assertTrue(NfcDecision.ready(NfcPolicy.NFC_ONLY,false,true))
 }
}
