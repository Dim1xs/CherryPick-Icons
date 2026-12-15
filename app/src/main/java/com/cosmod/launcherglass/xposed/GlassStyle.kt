package com.cosmod.launcherglass.xposed

import android.graphics.ColorMatrixColorFilter
import android.graphics.Bitmap
import android.os.Bundle
import com.cosmod.launcherglass.ui.SettingsDefaults
import com.cosmod.launcherglass.ui.SettingsProvider
import com.cosmod.launcherglass.ui.kyantMaximum
import com.cosmod.launcherglass.util.AutoIconStyle

enum class FolderBackdrop { OWN, ICON, TRANSPARENT }

data class GlassStyle(val liquid:Boolean,val width:Int,val distortion:Int,
    val radius:Int,val opacity:Int,val filter:ColorMatrixColorFilter?,val folder:Boolean=false,val plateColor:Int?=null,val extendedLens:Boolean=false,val exactLensRadius:Boolean=false,val colorOnly:Boolean=false,val kyant:KyantOptics?=null,val finish:GlassFinish=PrefsHelper.glassFinish,val cornerField:Bitmap?=null,
    val folderBackdrop: FolderBackdrop = FolderBackdrop.OWN, val widgetRefraction: Boolean = false,
    val widgetBackdrop: Boolean = false,
    val christmas:ChristmasGlass?=null,val christmasScale:Float=1f,
    val christmasIdentity:Int?=null){
    val needsBackdrop get()=!colorOnly && (radius>0 || kyant?.needsBackdrop==true || christmas!=null)
    internal fun withChristmas(settings:ChristmasGlass)=copy(liquid=false,radius=settings.blurRadius,
        opacity=settings.plateOpacity.takeIf { it>=0 } ?: opacity.coerceAtMost(24),kyant=null,finish=GlassFinish(),christmas=settings)
    internal fun withoutEdgeHighlight()=if(kyant!=null && kyant.highlight>0)
        copy(kyant=kyant.copy(highlight=0))else this
    internal val hasSmoothLens get()=liquid && !exactLensRadius && cornerField==null
    companion object {
        fun icons():GlassStyle {
            val style=GlassStyle(PrefsHelper.liquidGlass,PrefsHelper.liquidWidth,PrefsHelper.liquidDistortion,
            if(PrefsHelper.colorOnly)0 else PrefsHelper.blurRadius,if(PrefsHelper.colorOnly)100 else PrefsHelper.bgOpacity,
            if(PrefsHelper.colorOnly)null else PrefsHelper.blurColorFilter,plateColor=PrefsHelper.plateColor(SurfaceTone.base()),colorOnly=PrefsHelper.colorOnly,
                kyant=PrefsHelper.kyant.forMode(PrefsHelper.blurStyle).takeIf {PrefsHelper.kyantGlass})
            val christmas=PrefsHelper.christmas
            return if(PrefsHelper.blurStyle==com.cosmod.launcherglass.util.MaterialMode.CHRISTMAS)style.withChristmas(christmas)else style
        }
    }
}

data class KyantOptics @JvmOverloads constructor(val width:Int,val distortion:Int,val highlight:Int,val dispersion:Int=50,val vibrancy:Int=100){
    fun forMode(mode:Int)=if(mode==SettingsProvider.BLUR_STYLE_FROSTED)copy(width=0,distortion=0,highlight=0,dispersion=0,vibrancy=100)else this
    val needsBackdrop get()=distortion>0 || highlight>0 || dispersion>0 || vibrancy!=100
    val light get()=highlight*.0035f
    val dispersionFactor get()=dispersion*.01f
    val vibrancyFactor get()=vibrancy*.01f
    fun band(edge:Float, widget:Boolean=false)=
        edge*(if(widget) .015f+.15f*width/(width+60f) else .025f+width*.00225f)
    fun amount(edge:Float, widget:Boolean=false):Float {
        val strength=distortion*.0018f
        // Capping displacement relative to the band avoids folding the sampled edge.
        return if(widget)band(edge,widget)*.52f*strength/(strength+.18f) else edge*distortion*.0018f
    }
    internal fun setting(key:String):Int = when(key) {
        SettingsProvider.KEY_KYANT_WIDTH -> width
        SettingsProvider.KEY_KYANT_DISTORTION -> distortion
        SettingsProvider.KEY_KYANT_HIGHLIGHT -> highlight
        SettingsProvider.KEY_KYANT_DISPERSION -> dispersion
        SettingsProvider.KEY_KYANT_VIBRANCY -> vibrancy
        else -> error("Unknown Kyant setting: $key")
    }

    companion object {
        internal val automatic=KyantOptics(55,350,AutoIconStyle.DEFAULT_EDGE_HIGHLIGHT,15,100)
        internal fun forAutomaticIcons(bundle: Bundle, settings: Bundle = bundle) =
            forAutomaticIcons(bundle::getInt,settings::getBoolean)

        internal fun forAutomaticIcons(integer:(String,Int)->Int,boolean:(String,Boolean)->Boolean):KyantOptics {
            fun value(key:String)=integer(key,AutoIconStyle.defaults.getValue(key)).coerceIn(AutoIconStyle.range(key))
            return automatic.copy(width=value(AutoIconStyle.EDGE_WIDTH),distortion=value(AutoIconStyle.REFRACTION),
                dispersion=value(AutoIconStyle.DISPERSION),vibrancy=value(AutoIconStyle.LENS_VIBRANCY),
                highlight=if(boolean(SettingsProvider.KEY_DEVELOPER_MODE,false) &&
                    boolean(SettingsProvider.KEY_AUTO_EDGE_HIGHLIGHT,false))value(AutoIconStyle.EDGE_HIGHLIGHT) else 0)
        }
        internal fun read(bundle:Bundle?=null,key:(String)->String={it}):KyantOptics {
            fun number(base:String):Int {
                val default=SettingsDefaults.integer(base)
                return (bundle?.getInt(key(base),default) ?: default).coerceIn(0,kyantMaximum(base))
            }
            return KyantOptics(number(SettingsProvider.KEY_KYANT_WIDTH),number(SettingsProvider.KEY_KYANT_DISTORTION),
                number(SettingsProvider.KEY_KYANT_HIGHLIGHT),
                number(SettingsProvider.KEY_KYANT_DISPERSION),
                number(SettingsProvider.KEY_KYANT_VIBRANCY))
        }
    }
}
