package dev.relay.tv.data.smb

import android.annotation.SuppressLint
import com.hierynomus.security.Mac
import com.hierynomus.security.SecurityException
import com.hierynomus.security.jce.JceSecurityProvider
import java.security.NoSuchAlgorithmException
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import kotlin.experimental.xor

internal class SmbSecurityProvider : JceSecurityProvider() {
    override fun getMac(name: String): Mac = try {
        super.getMac(name)
    } catch (e: SecurityException) {
        // SMBJ 0.15.0 JceMac wraps a missing platform MAC in its own SecurityException.
        if (!name.equals("AesCmac", ignoreCase = true) || e.cause !is NoSuchAlgorithmException) throw e
        AesCmac()
    }
}

/** RFC 4493. State holds the chaining value XORed with the pending (possibly final) block. */
internal class AesCmac : Mac {
    // CMAC requires the raw AES permutation of one block. No message is encrypted in ECB mode.
    @SuppressLint("GetInstance")
    private val aes = Cipher.getInstance("AES/ECB/NoPadding")
    private val state = ByteArray(16)
    private var used = 0

    override fun init(key: ByteArray) {
        reset()
        aes.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"))
    }

    override fun update(b: Byte) {
        // A full block receives K1 if it ends the message. Wait for another byte to commit it.
        if (used == 16) {
            aes.doFinal(state, 0, 16, state, 0)
            used = 0
        }
        state[used] = state[used] xor b
        used++
    }

    override fun update(array: ByteArray) = update(array, 0, array.size)

    override fun update(array: ByteArray, offset: Int, length: Int) {
        require(offset >= 0 && length >= 0 && offset <= array.size - length)
        for (i in offset until offset + length) update(array[i])
    }

    private fun doubleBlock(block: ByteArray) {
        var carry = 0
        for (i in block.indices.reversed()) {
            val value = block[i].toInt() and 0xff
            block[i] = ((value shl 1) or carry).toByte()
            carry = value ushr 7
        }
        block[15] = block[15] xor (0x87 and -carry).toByte()
    }

    override fun doFinal(): ByteArray {
        val subkey = ByteArray(16)
        try {
            aes.doFinal(subkey, 0, 16, subkey, 0)
            doubleBlock(subkey) // K1
            if (used < 16) {
                doubleBlock(subkey) // K2
                state[used] = state[used] xor 0x80.toByte()
            }
            for (i in state.indices) state[i] = state[i] xor subkey[i]
            return aes.doFinal(state)
        } finally {
            subkey.fill(0)
            reset()
        }
    }

    override fun reset() {
        state.fill(0)
        used = 0
    }
}
