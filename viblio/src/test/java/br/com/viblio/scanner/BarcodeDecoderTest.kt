package br.com.viblio.scanner

import br.com.centralcasa.books.Isbn
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import org.junit.Assert.*
import org.junit.Test
import java.util.Random

class BarcodeDecoderTest {
    @Test fun validatesAndNormalizesBookCodes(){
        assertEquals("9780134685991",Isbn.normalize("978-0-13-468599-1"))
        assertEquals("0134685997",Isbn.normalize("0 134685997"))
        assertEquals("080442957X",Isbn.normalize("080442957x"))
        listOf("9780134685992","4006381333931","https://example.test/9780134685991","9".repeat(1000),"", "0134685990").forEach {assertNull(it,Isbn.normalize(it))}
    }
    @Test fun searchesTheEquivalentTenAndThirteenDigitEdition(){
        assertEquals(listOf("9780134685991","0134685997"),Isbn.variants("9780134685991"))
        assertEquals(listOf("0134685997","9780134685991"),Isbn.variants("0134685997"))
    }
    private fun barcode(value:String,w:Int=640,h:Int=180):ByteArray {
        val matrix=MultiFormatWriter().encode(value,BarcodeFormat.EAN_13,w,h)
        return ByteArray(w*h){i->if(matrix[i%w,i/w])0 else 255.toByte()}
    }
    private fun rotate90(src:ByteArray,w:Int,h:Int):ByteArray {
        val out=ByteArray(src.size)
        for(y in 0 until h)for(x in 0 until w)out[x*h+(h-1-y)]=src[y*w+x]
        return out
    }
    private fun boxBlur(src:ByteArray,w:Int,h:Int,radius:Int):ByteArray {
        val tmp=ByteArray(src.size)
        for(y in 0 until h){
            val row=y*w
            for(x in 0 until w){
                var sum=0;var count=0
                for(dx in -radius..radius){
                    val nx=(x+dx).coerceIn(0,w-1)
                    sum+=src[row+nx].toInt() and 0xFF;count++
                }
                tmp[row+x]=(sum/count).toByte()
            }
        }
        val out=ByteArray(src.size)
        for(y in 0 until h){
            for(x in 0 until w){
                var sum=0;var count=0
                for(dy in -radius..radius){
                    val ny=(y+dy).coerceIn(0,h-1)
                    sum+=tmp[ny*w+x].toInt() and 0xFF;count++
                }
                out[y*w+x]=(sum/count).toByte()
            }
        }
        return out
    }
    @Test fun readsUprightAndRotatedLocally(){
        val data=barcode("9780134685991");val decoder=BarcodeDecoder()
        assertEquals("9780134685991",decoder.decode(data,640,180))
        val rotated=rotate90(data,640,180)
        assertEquals("9780134685991",decoder.decode(rotated,180,640))
    }
    @Test fun readsBlurryLowContrastAndNoisyBarcodesFromLowQualityCameras(){
        val decoder=BarcodeDecoder()
        val raw=barcode("9788535902778",640,220)

        // 1) Low contrast hazy lens (values squeezed into 100..148)
        val hazy=ByteArray(raw.size){i->
            val v=raw[i].toInt() and 0xFF
            (100+(v*48)/255).toByte()
        }
        assertEquals("9788535902778",decoder.decode(hazy,640,220))

        // 2) Out-of-focus blur + ISO sensor noise
        val blurred=boxBlur(hazy,640,220,radius=2)
        val rng=Random(42)
        val noisyBlurry=ByteArray(blurred.size){i->
            val v=(blurred[i].toInt() and 0xFF)+rng.nextInt(25)-12
            v.coerceIn(0,255).toByte()
        }
        assertEquals("9788535902778",decoder.decode(noisyBlurry,640,220))

        // 3) Same degraded barcode rotated 90 degrees (portrait phone on landscape sensor)
        val rotatedDegraded=rotate90(noisyBlurry,640,220)
        assertEquals("9788535902778",decoder.decode(rotatedDegraded,220,640))

        // 4) Inverted barcode (light bars on dark back cover)
        val inverted=ByteArray(raw.size){i->(255-(raw[i].toInt() and 0xFF)).toByte()}
        assertEquals("9788535902778",decoder.decode(inverted,640,220))
    }
    @Test fun readsSmallBarcodeEmbeddedInHighResFrame(){
        val decoder=BarcodeDecoder()
        val fw=1280;val fh=720
        val frame=ByteArray(fw*fh){230.toByte()}
        val bw=460;val bh=150
        val bc=boxBlur(barcode("9780134685991",bw,bh),bw,bh,radius=1)
        val ox=(fw-bw)/2;val oy=(fh-bh)/2
        for(y in 0 until bh){
            System.arraycopy(bc,y*bw,frame,(oy+y)*fw+ox,bw)
        }
        assertEquals("9780134685991",decoder.decode(frame,fw,fh))
    }
    @Test fun ignoresNonBooksAndInvalidOrOversizedFrames(){
        val decoder=BarcodeDecoder()
        assertNull(decoder.decode(barcode("4006381333931"),640,180))
        assertNull(decoder.decode(ByteArray(1),640,480))
        assertNull(decoder.decode(ByteArray(1),Int.MAX_VALUE,Int.MAX_VALUE))
        assertNull(decoder.decode(ByteArray(640*480){255.toByte()},640,480))
    }
}
