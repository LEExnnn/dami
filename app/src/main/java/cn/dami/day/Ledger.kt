package cn.dami.day

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

data class Row(val entry: Entry, val op: String, val conflict: Entry? = null, val planBase: Entry? = null)
data class Changes(val cursor: Long, val rows: List<Row>, val epoch:String="") {
    fun body(family: String) = JSONObject().put("cursor",cursor).put("family",family).put("epoch",epoch)
        .put("changes",JSONArray().also { a -> rows.forEach { a.put(it.entry.json().put("op",it.op)) } })
}

data class Page(val family: String, val role: Role, val cursor: Long, val more: Boolean,
                val items: List<Entry>, val acknowledgements: List<Ack>, val epoch:String="") {
    data class Ack(val op: String, val ok: Boolean, val entry: Entry, val accepted: Long)
    companion object {
        fun read(obj: JSONObject): Page {
            val items = obj.getJSONArray("items")
            val acks = obj.getJSONArray("acks")
            return Page(obj.getString("family"), requireNotNull(Role.from(obj.getString("role"))),
                obj.getLong("cursor"),obj.getBoolean("more"),
                List(items.length()){ Entry.read(items.getJSONObject(it)) },
                List(acks.length()) {
                    val j = acks.getJSONObject(it)
                    Ack(j.getString("op"), j.getBoolean("ok"), Entry.read(j.getJSONObject("entry")), j.optLong("accepted",-1L))
                },obj.optString("epoch",""))
        }
    }
}

data class Position(val cursor:Long=0L,val epoch:String="",val more:Boolean=false)

data class PhoneBatch(val entries:List<Entry>,val epoch:String?,val unresolved:Set<String> = emptySet())
data class ImportReport(val added:Int=0,val same:Int=0,val check:Int=0,val deferred:Int=0) {
    val text get() = "新增 $added 条 · 重复 $same 条 · 待核对 $check 条"+
        (if(deferred==0) "" else "。另有 $deferred 条未导入，请保留原件，核对身份或处理完待传记录再试。")
}

class Ledger(context: Context, name: String = "dami.db") : SQLiteOpenHelper(context,name,null,3) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE records(space TEXT, id TEXT, day TEXT NOT NULL, kind TEXT NOT NULL,
            payload TEXT NOT NULL, op TEXT NOT NULL, clash TEXT, plan_base TEXT, PRIMARY KEY(space,id))""")
        db.execSQL("CREATE INDEX days ON records(space,day)")
        db.execSQL("CREATE TABLE positions(space TEXT PRIMARY KEY,cursor INTEGER NOT NULL,epoch TEXT NOT NULL DEFAULT '',more INTEGER NOT NULL DEFAULT 0)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if(oldVersion<3) db.execSQL("ALTER TABLE records ADD COLUMN plan_base TEXT")
        if(oldVersion<2) {
            db.execSQL("ALTER TABLE positions ADD COLUMN epoch TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE positions ADD COLUMN more INTEGER NOT NULL DEFAULT 0")
            // Re-encode the 1.0 tombstones without free text. Do not disturb unsent edits.
            db.rawQuery("SELECT rowid,payload,clash FROM records WHERE payload LIKE ? OR clash LIKE ?",
                arrayOf("%\"deleted\":true%","%\"deleted\":true%")).use { c->
                while(c.moveToNext()) {
                    val v=ContentValues()
                    for(i in 1..2) if(!c.isNull(i)) {
                        val entry=Entry.read(JSONObject(c.getString(i)))
                        if(entry.deleted) v.put(if(i==1) "payload" else "clash",entry.json().toString())
                    }
                    if(v.size()>0) db.update("records",v,"rowid=?",arrayOf(c.getLong(0).toString()))
                }
            }
        }
    }
    private fun <T> write(run: () -> T): T {
        val db = writableDatabase
        db.beginTransaction()
        return try { run().also { db.setTransactionSuccessful() } } finally { db.endTransaction() }
    }

    private fun query(space: String, filter: String, vararg args: String): List<Row> =
        readableDatabase.rawQuery("SELECT payload,op,clash,plan_base FROM records WHERE space=? AND $filter",
            arrayOf(space,*args)).use { rows ->
            buildList {
                while(rows.moveToNext()) add(Row(Entry.read(JSONObject(rows.getString(0))),rows.getString(1),
                    rows.getString(2)?.let { Entry.read(JSONObject(it)) },rows.getString(3)?.let { Entry.read(JSONObject(it)) }))
            }
        }
    fun count(space: String, pending: Boolean = true): Int = readableDatabase.rawQuery(
        "SELECT COUNT(*) FROM records WHERE space=?" + (if (pending) " AND op<>'' AND clash IS NULL" else ""),
        arrayOf(space)).use { it.moveToFirst();it.getInt(0) }
    fun get(space: String,id: String) = query(space,"id=?", id).firstOrNull()
    fun conflicts(space: String) = query(space,"clash IS NOT NULL ORDER BY day DESC")
    fun day(space: String, day: LocalDate) = query(space,"day=? ORDER BY rowid",day.toString())
        .map { it.entry }.filterNot { it.deleted || it.kind == Kind.PLAN }
    fun range(space: String, from: LocalDate, to: LocalDate) =
        query(space,"day BETWEEN ? AND ? ORDER BY rowid",from.toString(),to.toString())
            .map { it.entry }.filterNot { it.deleted || it.kind==Kind.PLAN }
    fun appointments(space: String) = query(space,"kind='visit' ORDER BY day DESC")
        .map { it.entry }.filterNot { it.deleted }.sortedBy { it.day.at(it.minute) }
    fun planRow(space: String) = get(space,"family-plan")?.entry?.takeUnless { it.deleted }
    fun plan(space: String) = Plan.decode(planRow(space)?.detail)
    fun position(space: String) = readableDatabase.rawQuery(
        "SELECT cursor,epoch,more FROM positions WHERE space=?",arrayOf(space)).use {
        if(it.moveToFirst()) Position(it.getLong(0),it.getString(1),it.getInt(2)==1) else Position()
    }
    private fun advance(space:String, p:Position) {
        writableDatabase.execSQL("INSERT OR REPLACE INTO positions(space,cursor,epoch,more) VALUES(?,?,?,?)",
            arrayOf(space,p.cursor,p.epoch,if(p.more) 1 else 0))
    }
    fun outstanding(space:String) = readableDatabase.rawQuery(
        "SELECT COUNT(*) FROM records WHERE space=? AND (op<>'' OR clash IS NOT NULL)",
        arrayOf(space)).use{it.moveToFirst();it.getInt(0)}
    fun otherQueues(space:String):List<Pair<Role,Int>> = readableDatabase.rawQuery(
        "SELECT space,COUNT(*) FROM records WHERE space<>? AND space<>'local' AND (op<>'' OR clash IS NOT NULL) GROUP BY space",
        arrayOf(space)).use { c->buildList {
        while(c.moveToNext()) Role.from(c.getString(0).substringAfterLast('/'))?.let {add(it to c.getInt(1))}
    }}
    fun localTotal()=readableDatabase.rawQuery(
        "SELECT COUNT(*) FROM records WHERE space='local' AND payload NOT LIKE ?",arrayOf("%\"deleted\":true%")
    ).use { it.moveToFirst();it.getInt(0) }
    fun outgoing(space:String) = query(space,if(space=="local") "1=1" else "(op<>'' OR clash IS NOT NULL)")
        // The receiving phone may join an older backup where the other side is missing.
        .map { if(it.conflict!=null)it.protectEarlierPauses() else it.entry }
        .filter{ space!="local" || !it.deleted }
    fun transferBatch(space:String):PhoneBatch = write {
        val conflicts=conflicts(space).map {it.entry.id}.toSet()
        if(space=="local" && conflicts.isNotEmpty()) throw Message("本机有两份不同的记录，先核对再导出。")
        PhoneBatch(outgoing(space),position(space).epoch,conflicts)
    }
    fun batch(space: String): Changes = write {
        val pos=position(space)
        Changes(pos.cursor,query(space,"op<>'' AND clash IS NULL ORDER BY rowid LIMIT 50"),pos.epoch)
    }

    private fun put(space: String, value: Entry, op: String="", clash: Entry?=null, base:Entry?=null) {
        val v = ContentValues().apply {
            put("space",space);put("id",value.id);put("kind",value.kind.code);put("day",value.day.toString())
            if(base!=null && op.isNotEmpty() && clash==null && value.kind==Kind.PLAN && !value.deleted)
                put("plan_base",base.json().toString())
            put("payload",value.redacted().json().toString());put("op",op);put("clash",clash?.redacted()?.json()?.toString())
        }
        writableDatabase.replaceOrThrow("records",null,v)
    }

    /** Re-read at commit so a foreground sheet cannot overwrite a teammate's newer entry. */
    fun save(space: String, value: Entry, expected: Entry?): Boolean = write {
        if(value.kind.scheduled && value.id!=value.kind.key(value.day)) return@write false
        if(expected!=null && (expected.id!=value.id || expected.kind!=value.kind ||
                (value.kind!=Kind.VISIT && expected.day!=value.day))) return@write false
        val existing=get(space,value.id)
        val active=existing?.entry?.takeUnless { it.deleted }
        if(existing?.conflict!=null) return@write false
        val same=expected?.copy(rev=0) == active?.copy(rev=0)
        // A simultaneous change in the other field must not invalidate a food or time draft.
        val proposal=if(same) value else if(active!=null && value.kind==Kind.PLAN)
            combineIndependentPlanEdits(expected ?: defaultPlan(value.by),value,active) ?: return@write false
            else return@write false
        val rev=existing?.entry?.rev ?: 0
        val base=when {
            proposal.kind!=Kind.PLAN || space=="local" -> null
            existing==null -> defaultPlan(value.by)
            existing.op.isNotEmpty() -> existing.planBase
            else -> active
        }
        put(space,proposal.copy(rev=rev),if (space=="local") "" else uid(),base=base)
        true
    }
    fun resolve(space: String, row: Row, keepMine: Boolean, mineFoods:Boolean=keepMine, who:Role=row.entry.by): Boolean = write {
        val remote=row.conflict ?: return@write false
        if(!who.canEdit(row.entry.kind.code) || get(space,row.entry.id)!=row) return@write false
        if(row.canChooseParts()) {
            val resolved=row.reviewPlan(keepMine,mineFoods,who)
            if(resolved.sameContent(remote)) put(space,remote)
            else put(space,resolved,if(space=="local") "" else uid(),base=remote)
        } else if(keepMine) put(space,row.entry.copy(rev=remote.rev),if(space=="local") "" else uid()) else put(space,remote)
        true
    }

    private fun concurrent(space:String,here:Row,remote:Entry) {
        val base=here.planBase
        val combined=if(base!=null && here.conflict==null && base.rev==here.entry.rev && remote.rev>base.rev)
            combineIndependentPlanEdits(base,here.entry,remote) else null
        when {
            combined==null -> {
                // A third phone may edit the clock while a previous conflict is still open.
                // Never forget a pause seen on the displaced side of that conflict.
                val held=here.protectEarlierPauses()
                put(space,held,here.op,remote)
            }
            combined.sameContent(remote) -> put(space,remote)
            else -> put(space,combined,uid(),base=remote)
        }
    }

    private fun received(space:String,role:Role,old:Entry,remote:Entry) {
        if(role.planner && old.canCombinePlan() && remote.canCombinePlan() && remote.note.isEmpty() &&
            Pantry.decode(old.note)?.empty==false) {
            // A 1.1 phone sent its clock without a food list. Use the new times now.
            // Hold both options for review, with no menu or automatic re-upload.
            put(space,remote.copy(note=old.note,by=role),uid(),remote)
        } else put(space,remote)
    }

    fun importLocal(space:String,role:Role):ImportReport = write {
        require(space!="local")
        require(conflicts("local").isEmpty()) { "本机记录需要核对" }
        importEntries(space,role,outgoing("local"))
    }
    /** A loaded remote row and a local record must be compared, even on a second pairing.
     * If two versions are already awaiting a decision, never silently replace one with a third. */
    fun importEntries(space:String,role:Role,packet:PhoneBatch):ImportReport = write {
        val cross=space!="local" && packet.epoch!=position(space).epoch
        importEntries(space,role,packet.entries,if(cross) packet.entries.map {it.id}.toSet() else packet.unresolved)
    }
    fun importEntries(space:String,role:Role,incoming:List<Entry>,verify:Set<String> = emptySet()):ImportReport = write {
        var added=0; var same=0; var check=0; var deferred=0
        for(source in incoming) {
            if(space!="local" && (!role.canEdit(source.kind.code) ||
                    (source.kind==Kind.HAND && source.by!=role))) { deferred++;continue }
            val here=get(space,source.id)
            val candidate=source.copy(by=if(space=="local") source.by else role,rev=0).redacted()
            when {
                here!=null && (candidate.sameContent(here.entry) || here.conflict?.let{candidate.sameContent(it)}==true) -> same++
                here!=null && (here.op.isNotEmpty() || here.conflict!=null) -> deferred++
                here!=null -> {
                    put(space,candidate.copy(rev=here.entry.rev),if(space=="local") "" else uid(),here.entry)
                    check++
                }
                candidate.deleted -> same++
                candidate.id in verify -> {
                    put(space,candidate,if(space=="local") "" else uid(),candidate.copy(deleted=true).redacted())
                    check++
                }
                else -> { put(space,candidate,if(space=="local") "" else uid()); added++ }
            }
        }
        ImportReport(added,same,check,deferred)
    }

    /** A restored snapshot may reuse revision numbers. Never replay the phone's edits into
     * a different generation without first showing the differences to a caregiver. */
    fun replaceAfterRestore(space:String, role:Role, pos:Position, snapshot:List<Entry>):Int = write {
        require(!pos.more && pos.epoch.isNotBlank() && pos.epoch!=position(space).epoch)
        val old=query(space,"1=1").associateBy{it.entry.id}
        val fresh=snapshot.associateBy{it.id}
        writableDatabase.delete("records","space=?",arrayOf(space))
        fresh.values.forEach { put(space,it) }
        var conflicts=0
        for((id,row) in old) {
            // A restored family can replace the remote side before the parents
            // review it. Carry forward pauses already visible in the open dispute.
            val local=if(row.conflict!=null)row.protectEarlierPauses() else row.entry
            val remote=fresh[id] ?: local.copy(rev=0,deleted=true).redacted()
            if (local.sameContent(remote) || !role.canEdit(local.kind.code) ||
                (local.kind==Kind.HAND && local.by!=role)) continue
            put(space,local.copy(rev=remote.rev),uid(),remote)
            conflicts++
        }
        advance(space,pos)
        conflicts
    }
    /** Ack and cursor move atomically. A later local edit stays queued after the original ack. */
    fun accept(space: String, result: Page) = write {
        val old=position(space)
        check(old.epoch==result.epoch && result.cursor>=old.cursor)
        for(ack in result.acknowledgements) {
            val remote=ack.entry
            val here=get(space,remote.id) ?: continue
            when {
                !ack.ok -> concurrent(space,here,remote)
                here.op==ack.op -> received(space,result.role,here.entry,remote)
                ack.accepted==remote.rev -> put(space,here.entry.copy(rev=remote.rev),here.op,base=remote)
                else -> put(space,here.entry,here.op,remote)
            }
        }
        for(e in result.items) {
            val here=get(space,e.id)
            if (here==null) put(space,e)
            else if (here.entry.rev < e.rev) {
                if(here.op.isEmpty()) received(space,result.role,here.entry,e)
                else if ((here.conflict?.rev ?: -1L)<e.rev) concurrent(space,here,e)
            }
        }
        advance(space,Position(result.cursor,result.epoch,result.more))
    }
}
