package cn.dami.day

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom
import java.text.Normalizer
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import org.json.JSONObject

/** A phone transfer contains records only. The new phone must pair independently.
 * No token, address, server key, signing key, preference, or unencrypted temporary file. */
object PhoneTransfer {
    private val label="DamiDayPhone1".toByteArray()
    private const val limit=12*1024*1024
    private fun cipher(mode:Int,phrase:String,salt:ByteArray,iv:ByteArray):Cipher {
        require(phrase.trim().length>=10 && phrase.length<=128)
        val chars=Normalizer.normalize(phrase,Normalizer.Form.NFC).toCharArray()
        val spec=PBEKeySpec(chars,salt,600_000,256)
        chars.fill('\u0000')
        val key=try { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded }
            finally {spec.clearPassword()}
        try {
            return Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(mode,SecretKeySpec(key,"AES"),GCMParameterSpec(128,iv))
                updateAAD(label)
            }
        } finally {key.fill(0)}
    }
    private fun valid(e:Entry):Boolean {
        if(e.day.year !in 2000..2099 || e.minute !in 0..1439 || e.amount !in 0..999 || e.note.length>400 ||
            e.detail.length>80 || e.rev<0L || !e.by.canEdit(e.kind.code) ||
            listOf(e.note,e.detail).any{ s -> s.any{(it.code<32 && it!='\n' && it!='\t') || it.code==127} }) return false
        if(e.kind==Kind.PLAN) return e.day.toString()=="2000-01-01" && e.id=="family-plan" &&
            !e.deleted && e.state==DONE && e.detail==Plan.decode(e.detail).encode()
        if(e.kind.scheduled) {
            if(e.id!=e.kind.key(e.day)) return false
        } else if(!runCatching { val id=UUID.fromString(e.id);id.toString()==e.id && id.version()==4 && id.variant()==2 }.getOrDefault(false)) return false
        if(e.deleted) return true
        if(e.state!=DONE && !(e.kind.scheduled && e.state==SKIP) && !(e.kind==Kind.VISIT && e.state==PLANNED)) return false
        if(e.amount>0 && (!e.kind.milk || !e.done || e.detail==NURSED)) return false
        return when {
            e.kind==Kind.HAND -> e.detail in handoffDurations && (e.meetAt==null || e.meetAt!! in 390..1320)
            e.kind==Kind.VISIT -> e.note.isNotBlank() && e.note.length<=100
            e.kind.supplement && e.done -> e.detail==USED || e.detail==UNUSED
            else -> true
        }
    }
    fun write(out:OutputStream,space:String,phrase:String,packet:PhoneBatch) {
        val records=packet.entries
        require(records.isNotEmpty() && records.all(::valid))
        val rng=SecureRandom()
        val salt=ByteArray(16).also(rng::nextBytes)
        val iv=ByteArray(12).also(rng::nextBytes)
        val c=cipher(Cipher.ENCRYPT_MODE,phrase,salt,iv)
        out.write(label);out.write(salt);out.write(iv)
        var total=0
        fun line(s:String) {
            val bytes=(s+"\n").toByteArray()
            total+=bytes.size
            if(total>limit) throw Message("记录太多，请先和家人同步后再导出。")
            c.update(bytes)?.let(out::write)
        }
        line(JSONObject().put("space",space).put("count",records.size).put("epoch",packet.epoch).toString())
        for(e in records) line(e.redacted().json().put("verify",e.id in packet.unresolved).toString())
        out.write(c.doFinal())
        out.flush()
    }
    fun read(input:InputStream,space:String,phrase:String):PhoneBatch {
        val storage=ByteArrayOutputStream()
        val part=ByteArray(8192)
        while(true) {
            val size=input.read(part)
            if(size<0) break
            if(size+storage.size()>limit+128) throw Message("文件太大，请选择手机导出的 .dami 文件。")
            storage.write(part,0,size)
        }
        val bytes=storage.toByteArray()
        val n=label.size
        require(bytes.size>=n+44 && bytes.copyOfRange(0,n).contentEquals(label))
        val c=cipher(Cipher.DECRYPT_MODE,phrase,bytes.copyOfRange(n,n+16),bytes.copyOfRange(n+16,n+28))
        val lines=String(c.doFinal(bytes,n+28,bytes.size-n-28),Charsets.UTF_8).lineSequence().iterator()
        val meta=JSONObject(lines.next())
        val origin=meta.getString("space")
        if(space!=origin) throw Message(if(origin=="local") "这份是本机记录。请先切换至本机模式，再导入。"
            else "请先用原来家庭、原来身份的家庭码连接后再导入。")
        val expected=meta.getInt("count")
        require(expected in 1..80000)
        val epoch=if(meta.has("epoch")) meta.getString("epoch") else null
        val verify=hashSetOf<String>()
        val ids=hashSetOf<String>()
        val list=ArrayList<Entry>(expected)
        for(line in lines) if(line.isNotEmpty()) {
            val record=JSONObject(line)
            val e=Entry.read(record)
            if(record.optBoolean("verify",false)) verify.add(e.id)
            require(valid(e) && ids.add(e.id) && list.size<expected)
            list.add(e)
        }
        require(list.size==expected)
        return PhoneBatch(list,epoch,verify)
    }
}
