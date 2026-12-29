package cn.dami.day

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.core.content.FileProvider
import com.google.zxing.*
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.qrcode.QRCodeReader
import kotlinx.coroutines.*
import java.io.File

object PairCode {
    /** A valid alignment pattern can sometimes be missed even on an unobstructed code.
     * First use the camera detector (perspective correction). Then use the isolated
     * square decoder and a different threshold. Both go through the same parser.
     */
    internal fun decode(pixels: RGBLuminanceSource):String? {
        fun attempt(image:BinaryBitmap,hint:DecodeHintType):String? = try {
            val text=QRCodeReader().decode(image,mapOf(hint to true)).text.trim()
            if(text.length<700 && (text.startsWith("DM1|") || text.startsWith("DM2|"))) {
                Connection.parse(text)
                text
            } else null
        } catch (_:ReaderException){null} catch (_:Message){null}
        fun readRegion(region:LuminanceSource):String? {
            val image=BinaryBitmap(HybridBinarizer(region))
            // The camera detector samples along rows. A second pass across columns
            // recovers some tilted, densely encoded cards it can miss. For a square
            // close-up, also try each raw orientation without estimating perspective.
            val square=region.width in region.height*3/4..region.height*4/3
            try {
                repeat(if(square) 4 else 2) { i->
                    if(i>0) image.blackMatrix.rotate90()
                    if(i<2) attempt(image,DecodeHintType.TRY_HARDER)?.let{return it}
                    if(square) attempt(image,DecodeHintType.PURE_BARCODE)?.let{return it}
                }
            } catch (_:ReaderException) { /* try a different threshold below */ }
            return attempt(BinaryBitmap(GlobalHistogramBinarizer(region)),DecodeHintType.TRY_HARDER)
        }
        readRegion(pixels)?.let{return it}
        val side=minOf(pixels.width,pixels.height)
        if(side==maxOf(pixels.width,pixels.height)) return null
        return readRegion(pixels.crop((pixels.width-side)/2,(pixels.height-side)/2,side,side))
    }

    fun read(file: File): String? {
        val header=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        BitmapFactory.decodeFile(file.path,header)
        var sample=1
        while(maxOf(header.outWidth,header.outHeight)/sample>1800) sample*=2
        val img=BitmapFactory.decodeFile(file.path,BitmapFactory.Options().apply{inSampleSize=sample}) ?: return null
        return try {
            val values=IntArray(img.width*img.height)
            img.getPixels(values,0,img.width,0,0,img.width,img.height)
            val pixels=RGBLuminanceSource(img.width,img.height,values)
            decode(pixels)
        } finally {img.recycle()}
    }
}

@Composable fun Scan(ui: Ui,received: (String)->Unit) {
    val app=ui.app
    val file=remember { File(app.cacheDir,"pair/family.jpg") }
    val uri=remember {FileProvider.getUriForFile(app,app.packageName+".files",file)}
    var busy by rememberSaveable {mutableStateOf(false)}
    val camera=rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        ui.scope.launch {
            val result=withContext(Dispatchers.IO) {
                try { if(ok) runCatching{ PairCode.read(file) }.getOrNull() else null }
                finally { file.delete() }
            }
            busy=false
            if(result!=null) received(result) else if(ok) ui.show("没读到家庭码。请正对屏幕，只拍一个码，居中、四边留白。也可粘贴文字。")
        }
    }
    Soft(if(busy) "正在识别…" else "拍一下家庭二维码",Modifier.fillMaxWidth(),Icons.Rounded.QrCodeScanner) {
        if(!busy) {
            file.parentFile?.mkdirs()
            file.delete()
            busy=true
            try { camera.launch(uri) }
            catch(_:Exception) { busy=false;ui.show("手机相机无法使用，请粘贴家庭码。") }
        }
    }
}
