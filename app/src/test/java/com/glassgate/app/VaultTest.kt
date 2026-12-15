package com.glassgate.app
import org.junit.Test
import org.junit.Assert.*
class VaultTest{
 @Test fun pinFormat(){assertTrue(Vault.validPin("123456"));assertFalse(Vault.validPin("1234"));assertFalse(Vault.validPin("abcdef"))}
 @Test fun saltedDerivation(){val a=ByteArray(16);val b=ByteArray(16){1};assertArrayEquals(Vault.derive("123456",a),Vault.derive("123456",a));assertFalse(Vault.derive("123456",a).contentEquals(Vault.derive("123456",b)));assertFalse(Vault.derive("123456",a).contentEquals(Vault.derive("654321",a)))}
}
