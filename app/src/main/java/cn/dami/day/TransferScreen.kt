package cn.dami.day

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.*
import kotlinx.coroutines.*

@Composable fun Transfer(ui:Ui) {
    val info=ui.info
    val app=ui.app
    val space=remember{app.space}
    val who=remember{ui.who}
    val count=if(app.linked) info.pending+info.clashes.size else info.localCount
    var import by remember{mutableStateOf(false)}
    var busy by remember{mutableStateOf(false)}
    var password by remember{mutableStateOf("")}
    var again by remember{mutableStateOf("")}
    var result by remember{mutableStateOf("")}
    var error by remember{mutableStateOf("")}
    val scope=rememberCoroutineScope()
    fun process(uri:Uri?,reading:Boolean) {
        if(uri==null || busy) return
        if(password.isEmpty()) {error="请重新输入口令，再选文件。";return}
        val phrase=password
        busy=true; result="";error=""
        scope.launch {
            try {
                val receipt=withContext(Dispatchers.IO) {
                    check(app.space==space && app.role==who)
                    val content=ui.activity.contentResolver
                    if(reading) {
                        val entries=requireNotNull(content.openInputStream(uri)).use {PhoneTransfer.read(it,space,phrase)}
                        ensureActive()
                        app.importPhone(space,who,entries)
                    } else {
                        val records=app.ledger.transferBatch(space)
                        if(records.entries.isEmpty()) throw Message("当前没有需要导出的记录。")
                        requireNotNull(content.openOutputStream(uri,"wt")).use {PhoneTransfer.write(it,space,phrase,records)}
                        result="已加密导出 ${records.entries.size} 条。请在新手机核对后再清理旧手机。"
                        null
                    }
                }
                if(receipt!=null) {
                    app.afterWrite()
                    ui.open(Sheet.Receipt(receipt,false))
                }
                password="";again=""
            } catch(e:CancellationException) {throw e}
              catch(e:Exception) {
                error=(e as? Message)?.userText ?: if(reading) "口令不对，或选的文件不完整。没有导入。"
                    else "没能导出，请检查存储空间，保留旧手机再试。"
            } finally {busy=false}
        }
    }
    val save=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")){ process(it,false) }
    val open=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){ process(it,true) }
    SheetTitle(ui,"换手机与备份")
    Tip(if(app.linked) "先不要卸载旧手机。新手机用原来的家庭码连接，核对最近的几条记录，再清理旧手机。"
        else "先不要卸载。新手机选自己的称呼，保持本机模式，在这里导入。核对好记录，再连接家庭或清理旧手机。")
    Gap()
    Block(bg=LightMint,pad=14) {
        Words(if(app.linked) "这台手机 · "+who.label else "本机模式",19,Pine,true)
        if(app.linked) {
            Words(lastContact(app),16,Muted)
            Words("${info.pending} 条待上传 · ${info.clashes.size} 条待核对",17,Ink,true)
            Link("先试一次同步"){ui.syncNow()}
            Words("已同步的记录从电脑下载。这里仅导出当前身份没传完或待核对的本机版本。",16,Muted)
            if(info.localCount>0) Words("另有 ${info.localCount} 条本机模式记录，切换回本机模式可单独导出。",16,Earth,true)
        } else Words("可导出 ${info.localCount} 条本机记录。新手机也在本机模式导入。",17,Ink)
        if(info.otherQueues.isNotEmpty()) Words("另有原身份的记录。请用原码逐个连接后再处理。",16,Brick,true)
    }
    Gap()
    if(info.clashes.isNotEmpty()) Link("先核对两份记录"){ui.open(Sheet.Conflicts)}
    Row(Modifier.fillMaxWidth()) {
        Choice("旧手机导出",!import,Modifier.weight(1f)){if(!busy){ import=false;error="";result="";password="";again="" }}
        GapW(8)
        Choice("新手机导入",import,Modifier.weight(1f)){if(!busy){ import=true;error="";result="";password="";again="" }}
    }
    Gap()
    Words(if(import) "选旧手机生成的 .dami 文件。不同的记录留给你核对，不会自动覆盖。"
        else "请设至少 10 个字符的口令，单独保管。忘了无法恢复。文件不含家庭码。",16,Muted)
    @Composable fun Secret(value:String,title:String,change:(String)->Unit) {
        OutlinedTextField(value,{change(it.take(128));error="";result=""},Modifier.fillMaxWidth(),singleLine=true,
            visualTransformation=PasswordVisualTransformation(),enabled=!busy,label={Words(title,16,Muted)},
            keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password))
    }
    Gap(8)
    Secret(password,if(import) "原来的备份口令" else "新口令"){password=it}
    if(!import) { Gap(8);Secret(again,"再输一次口令"){again=it} }
    Gap()
    if(error.isNotEmpty()) {Tip(error,true);Gap()}
    if(result.isNotEmpty()) {Tip(result);Gap()}
    if(!import && count==0) Words("这台手机没有要另外导出的记录。",16,Pine,true)
    else Big(if(busy) "请稍等，正在处理…" else if(import) "选择文件并导入" else "保存加密文件",Modifier.fillMaxWidth(),enabled=!busy) {
        if(password.trim().length<10) {error="口令至少 10 个字符。";return@Big}
        if(!import && password!=again) {error="两次口令不一致，请再核对。";return@Big}
        try {
            if(import) open.launch(arrayOf("*/*"))
            else save.launch("小芽记录-${ui.today}-${who.label}.dami")
        } catch(_:Exception) {error="手机没有可用的文件管理器。"}
    }
    Gap(8);Words(if(import) "请在文件管理器里选旧手机导出的 .dami 文件。" else "文件选择器里，Downloads 是下载文件夹，SAVE 是保存。",15,Muted)
    Gap(8);Words("文件和口令分开保存。请勿把带宝宝记录的文件发到群里。",15,Muted)
}
