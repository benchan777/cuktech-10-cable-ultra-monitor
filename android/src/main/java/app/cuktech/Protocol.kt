package app.cuktech

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.experimental.xor

fun bytes(vararg a: Int) = ByteArray(a.size) { a[it].toByte() }

fun word(n: Int) = bytes(n, n shr 8)

fun ByteArray.u(i: Int) = this[i].toInt() and 255

fun ByteArray.le(i: Int = 0) = u(i) + 256 * u(i + 1)

fun ByteArray.be(i: Int) = u(i) * 256 + u(i + 1)

fun String.decode(size: Int): ByteArray {
    require(length == 2 * size && matches(Regex("[0-9a-fA-F]+")))
    return ByteArray(size) { substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}

fun String.checked(size: Int): ByteArray {
    val b = decode(size)
    require(b.dropLast(1).sum().toByte() == b.last())
    return b
}

fun ByteArray.hex() = joinToString("") { "%02X".format(it) }

private fun mac(key: ByteArray, data: ByteArray) =
    Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(key, algorithm))
        doFinal(data)
    }

// Standard BLE CCM, 12-byte nonce, no AAD, four-byte tag. AES is only the block primitive.
private class Ccm(key: ByteArray, iv: ByteArray, n: Int) {
    init {
        require(n in 0..65535)
    }

    val nonce = iv + bytes(0, 0, 0, 0) + word(n) + bytes(0, 0)
    private val aes =
        Cipher.getInstance("AES/ECB/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"))
        }

    private fun counter(i: Int, flags: Int = 2) =
        aes.doFinal(bytes(flags) + nonce + bytes(0, i shr 8, i))

    private fun transform(src: ByteArray, tag: Boolean): ByteArray {
        require(src.size <= 4095)
        val result = src.copyOf()
        var state = counter(src.size, 10)
        for (i in src.indices step 16) {
            val pad = if (tag) state else counter(1 + i / 16)
            for (j in 0 until minOf(16, src.size - i)) {
                if (tag) state[j] = state[j] xor src[i + j]
                else result[i + j] = src[i + j] xor pad[j]
            }
            if (tag) state = aes.doFinal(state)
        }
        if (!tag) return result
        val mask = counter(0)
        return ByteArray(4) { mask[it] xor state[it] }
    }

    fun seal(p: ByteArray) = transform(p, false) + transform(p, true)

    fun open(b: ByteArray): ByteArray {
        val p = transform(b.copyOf(b.size - 4), false)
        require(MessageDigest.isEqual(transform(p, true), b.copyOfRange(b.size - 4, b.size)))
        return p
    }
}

class Link(token: ByteArray, local: ByteArray, peer: ByteArray) {
    init {
        require(
            token.size == 12 && local.size == 16 && peer.size == 16 && !local.contentEquals(peer)
        )
    }

    private val salt = local + peer
    private val prk = mac(salt, token)
    private val info = "mible-login-info".toByteArray()
    private val keys = mac(prk, info + bytes(1))
    private val iv = mac(prk, keys + info + bytes(2))
    private val device = keys.copyOf(16)
    private val app = keys.copyOfRange(16, 32)
    val proof = mac(device, peer + local)
    val answer = mac(app, salt)
    private var sent = 0
    private var high = -1
    private var window = 0L

    fun send(p: ByteArray): ByteArray {
        val cipher = Ccm(app, iv.copyOfRange(4, 8), sent)
        return word(sent++) + cipher.seal(p)
    }

    fun read(b: ByteArray): Frame {
        require(b.size >= 11)
        val n = b.le()
        val age = high - n
        require(age < 64 && (age < 0 || window and (1L shl age) == 0L))
        val p = Ccm(device, iv.copyOf(4), n).open(b.copyOfRange(2, b.size))
        val frame = Frame(n, p, age > 0)
        if (age < 0) {
            window = (if (age <= -64) 0L else window shl -age) or 1L
            high = n
        } else window = window or (1L shl age)
        return frame
    }
}

class Channel {
    private var out = listOf<ByteArray>()
    private var count = 0
    private var next = 1
    private var data = byteArrayOf()
    var kind = 0

    fun start(code: Int, b: ByteArray): ByteArray {
        require(out.isEmpty() && b.size in 1..4101)
        out =
            (b.indices step 18).map {
                word(1 + it / 18) + b.copyOfRange(it, minOf(it + 18, b.size))
            }
        return bytes(0, 0, 0, code) + word(out.size)
    }

    fun receive(b: ByteArray, write: (ByteArray) -> Unit): ByteArray? {
        val seq = b.le()
        if (seq == 0) {
            val code = b.u(3)
            when (b.u(2)) {
                0 -> {
                    require(count == 0 && b.size == 6 && b.le(4) in 1..228)
                    count = b.le(4)
                    next = 1
                    kind = code
                    data = byteArrayOf()
                    write(bytes(0, 0, 1, 1))
                }
                1 ->
                    when (code) {
                        0 -> out = emptyList()
                        1 -> {
                            require(out.isNotEmpty())
                            out.forEach(write)
                        }
                        else -> error("Channel rejected")
                    }
                2 -> {
                    require(count == 0)
                    kind = code
                    write(bytes(0, 0, 3, 0))
                    return b.copyOfRange(4, b.size)
                }
                else -> error("Channel format")
            }
        } else {
            require(seq == next && seq <= count && b.size >= 3 && data.size + b.size <= 4103)
            data += b.copyOfRange(2, b.size)
            next++
            if (seq == count) {
                count = 0
                write(bytes(0, 0, 1, 0))
                return data
            }
        }
        return null
    }
}

class Login(
    private val token: ByteArray,
    private val nonce: ByteArray = ByteArray(16).also { SecureRandom().nextBytes(it) },
) {
    private val channel = Channel()
    private var link: Link? = null
    private var proven = false

    fun begin() = channel.start(11, nonce)

    fun process(b: ByteArray, write: (ByteArray) -> Unit) {
        val data = channel.receive(b, write) ?: return
        val keys = link
        when {
            channel.kind == 13 && keys == null -> link = Link(token, nonce, data)
            channel.kind == 12 && keys != null && !proven -> {
                require(MessageDigest.isEqual(keys.proof, data))
                write(channel.start(10, keys.answer))
                proven = true
            }
            else -> error("Unexpected proof")
        }
    }

    fun accept(b: ByteArray): Link {
        require(proven && b.contentEquals(bytes(33, 0, 0, 0)))
        return requireNotNull(link)
    }
}

data class Field(val key: Int, val type: Int, val data: ByteArray)

class Frame(val counter: Int, val p: ByteArray, val reordered: Boolean) {
    init {
        require(p.size >= 5 && p.le() and 4095 == p.size && p.u(1) shr 4 in 1..2)
    }

    val tid = p.le(2)
    val op = p.u(4)

    fun fields(): List<Field> {
        require(p.u(1) shr 4 == 2 && op in 3..4)
        val buf = ByteBuffer.wrap(p).order(ByteOrder.LITTLE_ENDIAN)
        buf.position(5)
        fun short() = buf.short.toInt() and 65535
        val list = mutableListOf<Field>()
        repeat(buf.get().toInt() and 255) {
            val s = buf.get().toInt() and 255
            val id = short()
            if (op == 4 || short() == 0) {
                val descriptor = short()
                val data = ByteArray(descriptor and 4095)
                buf.get(data)
                if (id < 100) list.add(Field(100 * s + id, descriptor shr 12, data))
            }
        }
        require(!buf.hasRemaining())
        return list
    }
}
