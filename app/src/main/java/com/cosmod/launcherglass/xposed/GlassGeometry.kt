package com.cosmod.launcherglass.xposed

import android.graphics.*
import android.util.LruCache
import java.util.WeakHashMap
import kotlin.math.*

/** Native Flux alpha geometry, shared and baked once, never on live frames. */
internal object GlassGeometry {
    private data class ShapeKey(val w:Int,val h:Int,val hash:Long)
    data class MaskBox(val centerX:Float,val centerY:Float,val halfWidth:Float,val halfHeight:Float) {
        companion object { val FULL=MaskBox(.5f,.5f,.5f,.5f) }
    }
    private class Geometry(val key:ShapeKey,val alpha:ByteArray,val rounding:Float,val box:MaskBox){
        var field:Bitmap?=null
        // Only the contour rim needs the distance field; material creation
        // with the contour switched off reads alpha and rounding only.
        var depth:FloatArray?=null
    }
    private class NativeMask(val generation:Int,val geometry:Geometry)
    private data class RimKey(val shape:ShapeKey,val opacity:Int,val edgeOnly:Boolean,val optical:Boolean)
    private val nativeMasks=WeakHashMap<Bitmap,NativeMask>()
    private val contourFields=WeakHashMap<Bitmap,Bitmap>()
    // Sized for all plate, cluster and panel masks in use plus a history:
    // a 2 MiB limit held two large masks, so alternating shapes recomputed
    // their distance fields on the UI thread during drag and animations.
    private val shapes=object:LruCache<ShapeKey,Geometry>(16*1024*1024){
        override fun sizeOf(key:ShapeKey,value:Geometry)=value.alpha.size*5
    }
    private val rims=object:LruCache<RimKey,Bitmap>(12*1024*1024){
        override fun sizeOf(key:RimKey,value:Bitmap)=value.allocationByteCount
    }
    @Synchronized private fun geometry(mask:Bitmap):Geometry {
        nativeMasks[mask]?.takeIf {it.generation==mask.generationId}?.let {return it.geometry}
        val w=mask.width;val h=mask.height
        val pixels=IntArray(w*h)
        val readable=if(mask.config==Bitmap.Config.HARDWARE)mask.copy(Bitmap.Config.ARGB_8888,false)else mask
        readable.getPixels(pixels,0,w,0,0,w,h)
        if(readable!==mask)readable.recycle()
        val alpha=ByteArray(pixels.size)
        var hash=-3750763034362895579L
        for(i in pixels.indices){
            val a=pixels[i] ushr 24
            alpha[i]=a.toByte();hash=(hash xor a.toLong())*1099511628211L
        }
        val key=ShapeKey(w,h,hash)
        shapes.get(key)?.let {nativeMasks[mask]=NativeMask(mask.generationId,it);return it}
        // Curvature affects the lens; exact clipping uses the native alpha.
        var left=w;var top=h;var right=0;var bottom=0
        for(y in 0 until h){
            val row=y*w
            for(x in 0 until w)if((alpha[row+x].toInt() and 255)>=128){
                if(x<left)left=x;if(x>right)right=x
                if(y<top)top=y;if(y>bottom)bottom=y
            }
        }
        val edge=min(right-left+1,bottom-top+1).coerceAtLeast(1)
        var inset=0
        while(inset<edge/2 && (alpha[(top+inset).coerceIn(0,h-1)*w+(left+inset).coerceIn(0,w-1)].toInt() and 255)<128)inset++
        val rounding=(inset/(.29289322f*edge)).coerceIn(0f,.5f)
        com.cosmod.launcherglass.util.GlassLogger.limited("GlassGeometry","nativeMask"){"Native mask ${w}x$h, bounds=$left,$top,$right,$bottom, opticalCorner=$rounding"}
        val box=if(left<=right && top<=bottom)MaskBox(
            (left+right+1)*.5f/w,(top+bottom+1)*.5f/h,
            (right-left+1)*.5f/w,(bottom-top+1)*.5f/h
        )else MaskBox.FULL
        return Geometry(key,alpha,rounding,box).also {
            shapes.put(key,it);nativeMasks[mask]=NativeMask(mask.generationId,it)
        }
    }
    private fun depth(shape:Geometry):FloatArray = synchronized(shape) {
        shape.depth?.let {return@synchronized it}
        val depth=com.cosmod.launcherglass.util.EuclideanDistance.subpixelDepth(shape.alpha,shape.key.w,shape.key.h)
        shape.depth=depth
        depth
    }
    @Synchronized fun rounding(mask:Bitmap)=geometry(mask).rounding
    @Synchronized fun box(mask:Bitmap)=geometry(mask).box
    @Synchronized fun contourKey(mask:Bitmap):Any=geometry(mask).key
    /** Shared read-only coverage and inner distance for diffuse lighting. */
    data class LightField(val alpha:ByteArray,val depth:FloatArray)
    @Synchronized fun lightField(mask:Bitmap):LightField {
        val shape=geometry(mask)
        return LightField(shape.alpha,depth(shape))
    }
    /** Cached floating-point normals/depth of the actual contour, not a circular approximation. */
    // putShort writes the raw FP16 channel bits expected by RGBA_F16.
    @android.annotation.SuppressLint("HalfFloat")
    @Synchronized fun contourField(mask:Bitmap):Bitmap {
        contourFields[mask]?.let {return it}
        val scale=minOf(1f,192f/maxOf(mask.width,mask.height))
        val input=if(scale<1f)Bitmap.createScaledBitmap(mask,(mask.width*scale).roundToInt().coerceAtLeast(1),
            (mask.height*scale).roundToInt().coerceAtLeast(1),true)else mask
        val shape=geometry(input)
        shape.field?.let {contourFields[mask]=it;return it}
        val depth=depth(shape);val w=input.width;val h=input.height
        // Raster-mask stair steps become visible streaks when the lens displaces
        // by tens of pixels. Smooth only its normal field, leaving the mask intact.
        val horizontal=FloatArray(depth.size)
        val smooth=FloatArray(depth.size)
        val kernel=intArrayOf(1,4,6,4,1)
        for(y in 0 until h)for(x in 0 until w){
            var value=0f
            for(offset in -2..2)value+=depth[y*w+(x+offset).coerceIn(0,w-1)]*kernel[offset+2]
            horizontal[y*w+x]=value/16f
        }
        for(y in 0 until h)for(x in 0 until w){
            var value=0f
            for(offset in -2..2)value+=horizontal[(y+offset).coerceIn(0,h-1)*w+x]*kernel[offset+2]
            smooth[y*w+x]=value/16f
        }
        val range=maxOf(w,h).toFloat()
        val bytes=java.nio.ByteBuffer.allocateDirect(w*h*8).order(java.nio.ByteOrder.nativeOrder())
        for(y in 0 until h)for(x in 0 until w){
            val i=y*w+x
            val dx=smooth[y*w+(x-1).coerceAtLeast(0)]-smooth[y*w+(x+1).coerceAtMost(w-1)]
            val dy=smooth[(y-1).coerceAtLeast(0)*w+x]-smooth[(y+1).coerceAtMost(h-1)*w+x]
            val length=sqrt(dx*dx+dy*dy).coerceAtLeast(1f)
            bytes.putShort(android.util.Half.toHalf(dx/length*.5f+.5f))
            bytes.putShort(android.util.Half.toHalf(dy/length*.5f+.5f))
            bytes.putShort(android.util.Half.toHalf(max(0f,smooth[i]-.5f)/range))
            bytes.putShort(android.util.Half.toHalf(1f))
        }
        bytes.rewind()
        val field=Bitmap.createBitmap(w,h,Bitmap.Config.RGBA_F16)
        field.copyPixelsFromBuffer(bytes)
        shape.field=field;contourFields[mask]=field
        return field
    }
    fun rim(mask:Bitmap,edgeOnly:Boolean=false,
        opacity:Int=if(PrefsHelper.iconStroke)PrefsHelper.strokeOpacity else 0,optical:Boolean=false):Bitmap {
        val shape=geometry(mask)
        val key=RimKey(shape.key,opacity.coerceIn(0,if(optical)300 else 100),edgeOnly,optical)
        rims.get(key)?.let {return it}
        android.os.Trace.beginSection("CherryPick.rimBake")
        try {
        val width=mask.width;val height=mask.height
        val distance=depth(shape)
        val bitmap=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
        val pixels=IntArray(width*height)
        val edge=min(width,height).toFloat()
        val strength=key.opacity*(if(optical).009f else .016f)
        // Tabulate both exponential falloffs at 1/8 px; evaluating exp() twice
        // for every pixel dominated rim creation for large plates.
        val ringScale=if(optical)max(.9f,edge*.0175f) else if(edgeOnly)1.2f else max(.7f,edge*.010f)
        val bevelScale=max(1f,edge*.085f)
        val steps=(edge*4f+16f).toInt()
        val ringTable=FloatArray(steps) {exp(-(it/8f)/ringScale)}
        val bevelTable=if(edgeOnly)null else FloatArray(steps) {exp(-(it/8f)/bevelScale)}
        for(y in 0 until height)for(x in 0 until width){
            val i=y*width+x
            val coverage=(shape.alpha[i].toInt() and 255)/255f
            if(coverage==0f)continue
            val cx=x+.5f-width*.5f;val cy=y+.5f-height*.5f
            val d=max(distance[i]-.5f,0f)
            val step=d*8f
            val index=step.toInt()
            val fraction=step-index
            val ring=if(index+1<steps)ringTable[index]+(ringTable[index+1]-ringTable[index])*fraction else exp(-d/ringScale)
            val bevel=when {
                bevelTable==null -> 0f
                index+1<steps -> bevelTable[index]+(bevelTable[index+1]-bevelTable[index])*fraction
                else -> exp(-d/bevelScale)
            }
            // Fade diagonally into the dark lower-right reflection.
            val diagonal=(.5f+.5f*(cx/(width*.5f)*.65f+cy/(height*.5f)*.76f)/1.41f)
            val fade=((diagonal-.12f)/.76f).coerceIn(0f,1f)
            val shade=fade*fade*(3f-2f*fade)
            val white=((ring*(.32f-.285f*shade)+bevel*.018f*(1f-shade))*strength*coverage).coerceIn(0f,.95f)
            val dark=(ring*(.01f+.14f*shade)*strength*coverage).coerceIn(0f,.8f)
            val alpha=white+dark*(1-white)
            if(alpha<.002f)continue
            val c=(white/alpha*255).roundToInt().coerceIn(0,255)
            pixels[y*width+x]=Color.argb((alpha*255).roundToInt(),c,c,c)
        }
        bitmap.setPixels(pixels,0,width,0,0,width,height)
        synchronized(rims) {
            rims.get(key)?.let { existing -> bitmap.recycle(); return existing }
            rims.put(key,bitmap)
        }
        return bitmap
        } finally {android.os.Trace.endSection()}
    }
    fun wallpaperShader(bitmap:Bitmap)=BitmapShader(bitmap,Shader.TileMode.CLAMP,Shader.TileMode.CLAMP).apply {
        if(android.os.Build.VERSION.SDK_INT>=33)setFilterMode(BitmapShader.FILTER_MODE_LINEAR)
    }
}
