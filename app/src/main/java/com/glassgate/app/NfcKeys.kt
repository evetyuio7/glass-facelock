package com.glassgate.app

import android.app.Activity
import android.content.Context
import android.nfc.NfcAdapter
import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.Tag
import android.nfc.TagLostException
import android.nfc.tech.Ndef
import android.nfc.tech.NdefFormatable
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.ByteBuffer
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONArray
import org.json.JSONObject

internal data class NfcKey(val id:String,val name:String,val uidDigest:String,val digest:String,val uidOnly:Boolean)
internal object NfcKeys{
 const val MIME="application/vnd.glassfacelock.key"
 private const val ALIAS="glassgate_nfc_v1"
 private fun prefs(c:Context)=c.getSharedPreferences("nfc_keys",Context.MODE_PRIVATE)
 private fun b64(b:ByteArray)=Base64.encodeToString(b,Base64.NO_WRAP)
 private fun un64(s:String)=Base64.decode(s,Base64.NO_WRAP)
 private fun key():SecretKey{
  val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
  (ks.getKey(ALIAS,null) as? SecretKey)?.let{return it}
  return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").run{
   init(KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());generateKey()
  }
 }
 fun mode(c:Context)=try{NfcPolicy.valueOf(prefs(c).getString("mode","OFF")?:"OFF")}catch(_:Exception){NfcPolicy.OFF}
 @Synchronized fun setMode(c:Context,mode:NfcPolicy){
  if(mode!=NfcPolicy.OFF)require(list(c).isNotEmpty())
  check(prefs(c).edit().putString("mode",mode.name).commit());Sessions.clear()
 }
 @Synchronized fun list(c:Context):List<NfcKey>{
  val p=prefs(c);val data=p.getString("data",null)?:return emptyList()
  val iv=p.getString("iv",null)?:error("Missing key store IV")
  val cipher=Cipher.getInstance("AES/GCM/NoPadding")
  cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,un64(iv)))
  val plain=cipher.doFinal(un64(data))
  try{
   val arr=JSONArray(String(plain,Charsets.UTF_8))
   return List(arr.length()){i->val o=arr.getJSONObject(i);NfcKey(o.getString("id"),o.getString("name"),o.getString("uid"),o.getString("digest"),o.getBoolean("uidOnly"))}
  }finally{plain.fill(0)}
 }
 @Synchronized private fun save(c:Context,keys:List<NfcKey>){
  require(keys.size<=32)
  val arr=JSONArray()
  keys.forEach{k->arr.put(JSONObject().put("id",k.id).put("name",k.name).put("uid",k.uidDigest).put("digest",k.digest).put("uidOnly",k.uidOnly))}
  val plain=arr.toString().toByteArray(Charsets.UTF_8)
  try{
   val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,key())
   val e=prefs(c).edit().putString("iv",b64(cipher.iv)).putString("data",b64(cipher.doFinal(plain)))
   if(keys.isEmpty())e.putString("mode",NfcPolicy.OFF.name)
   check(e.commit());Sessions.clear()
  }finally{plain.fill(0)}
 }
 private fun sha(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes)
 private fun uidHash(uid:ByteArray)=b64(sha(uid))
 private fun digest(uid:ByteArray,secret:ByteArray?)=b64(sha(ByteBuffer.allocate(5+uid.size+(secret?.size?:0))
  .put(if(secret==null)0.toByte() else 1.toByte()).putInt(uid.size).put(uid).apply{if(secret!=null)put(secret)}.array()))
 private fun equalsDigest(a:String,b:String)=MessageDigest.isEqual(un64(a),un64(b))
 private fun isOurRecord(r:NdefRecord)=r.tnf==NdefRecord.TNF_MIME_MEDIA&&r.type.contentEquals(MIME.toByteArray(Charsets.US_ASCII))
 private fun token(message:NdefMessage?):ByteArray?{
  val records=message?.records?.filter(::isOurRecord)?:return null
  if(records.size!=1)return null
  val text=String(records[0].payload,Charsets.US_ASCII)
  if(!text.matches(Regex("[0-9a-f]{64}")))return null
  return ByteArray(32){i->text.substring(i*2,i*2+2).toInt(16).toByte()}
 }
 @Synchronized fun enroll(c:Context,tag:Tag,name:String,uidOnly:Boolean):NfcKey{
  val uid=tag.id?.takeIf{it.isNotEmpty()}?:error("Tag has no stable identifier.")
  val old=list(c);require(old.size<32){"Maximum 32 keys."}
  val uidDigest=uidHash(uid)
  require(old.none{equalsDigest(it.uidDigest,uidDigest)}){"This tag is already enrolled."}
  val label=name.trim().take(40).ifEmpty{"NFC key "+(old.size+1)}
  val secret=if(uidOnly)null else ByteArray(32).also{SecureRandom().nextBytes(it)}
  try{
   if(secret!=null){
    val hex=secret.joinToString(""){"%02x".format(it.toInt() and 255)}
    val message=NdefMessage(arrayOf(NdefRecord.createMime(MIME,hex.toByteArray(Charsets.US_ASCII))))
    val ndef=Ndef.get(tag)
    if(ndef!=null){
     try{
      ndef.connect()
      require(ndef.isWritable){"Read-only tag. Choose UID-only mode explicitly if you accept the risk."}
      val existing=ndef.ndefMessage
      require(existing==null||existing.records.all{it.tnf==NdefRecord.TNF_EMPTY||isOurRecord(it)}){"Tag contains other data. Use a dedicated blank tag."}
      require(ndef.maxSize>=message.toByteArray().size){"Tag is too small for this key."}
      ndef.writeNdefMessage(message)
      val read=token(ndef.ndefMessage)
      require(read!=null&&MessageDigest.isEqual(secret,read)){"Write verification failed. Retap the tag."}
      read.fill(0)
     }finally{try{ndef.close()}catch(_:Exception){}}
    }else{
     val format=NdefFormatable.get(tag)?:error("No writable NDEF support. Choose UID-only explicitly if acceptable.")
     try{format.connect();format.format(message)}finally{try{format.close()}catch(_:Exception){}}
    }
   }
   val k=NfcKey(UUID.randomUUID().toString(),label,uidDigest,digest(uid,secret),uidOnly)
   save(c,old+k)
   if(old.isEmpty())setMode(c,NfcPolicy.EITHER)
   return k
  }finally{secret?.fill(0)}
 }
 @Synchronized fun rename(c:Context,id:String,name:String){
  require(name.isNotBlank());save(c,list(c).map{if(it.id==id)it.copy(name=name.trim().take(40)) else it})
 }
 @Synchronized fun delete(c:Context,id:String){save(c,list(c).filter{it.id!=id})}
 enum class Result{MATCH,WRONG,RETRY,ERROR}
 @Synchronized fun verify(c:Context,tag:Tag):Result{
  try{
   val uid=tag.id?.takeIf{it.isNotEmpty()}?:return Result.WRONG
   val keys=list(c).filter{equalsDigest(it.uidDigest,uidHash(uid))}
   if(keys.isEmpty())return Result.WRONG
   if(keys.any{it.uidOnly&&equalsDigest(it.digest,digest(uid,null))})return Result.MATCH
   val ndef=Ndef.get(tag)?:return Result.WRONG
   val secret=try{ndef.connect();token(ndef.ndefMessage)}finally{try{ndef.close()}catch(_:Exception){}}
   if(secret==null)return Result.WRONG
   return try{if(keys.any{!it.uidOnly&&equalsDigest(it.digest,digest(uid,secret))})Result.MATCH else Result.WRONG}finally{secret.fill(0)}
  }catch(_:TagLostException){return Result.RETRY}
  catch(_:java.io.IOException){return Result.RETRY}
  catch(_:Exception){return Result.ERROR}
 }
}
/** Foreground reader only. No persistent/background NFC polling or intent-based authentication. */
internal class NfcReader(private val activity:Activity){
 private val adapter=NfcAdapter.getDefaultAdapter(activity)
 private var epoch=0
 val available get()=adapter!=null
 val enabled get()=adapter?.isEnabled==true
 fun start(onTag:(Tag)->Unit):Boolean{
  stop();val a=adapter?:return false
  if(!a.isEnabled)return false
  val generation=epoch
  return try{
   a.enableReaderMode(activity,{tag->activity.runOnUiThread{if(epoch==generation&&!activity.isFinishing)onTag(tag)}},
    NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_NFC_B or NfcAdapter.FLAG_READER_NFC_F or NfcAdapter.FLAG_READER_NFC_V or NfcAdapter.FLAG_READER_NFC_BARCODE,null)
   true
  }catch(_:Exception){false}
 }
 fun stop(){epoch++;try{adapter?.disableReaderMode(activity)}catch(_:Exception){}}
}
