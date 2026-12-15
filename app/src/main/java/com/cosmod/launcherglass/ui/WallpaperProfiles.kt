package com.cosmod.launcherglass.ui

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject

/** Appearance only: switching a wallpaper must never change layout or developer choices. */
internal object WallpaperProfiles {
    const val ENABLED="wallpaper_profiles_enabled"
    private const val FILE="wallpaper_profiles_v1"
    private const val ACTIVE="active"
    private val excluded=setOf(SettingsProvider.KEY_ENABLED,SettingsProvider.KEY_DEVELOPER_MODE,
        SettingsProvider.KEY_HIDE_HOME_GESTURE_BAR,SettingsProvider.KEY_SCENE_DRAG_BACKDROP,SettingsProvider.KEY_STATIC_ANIMATION_BLUR,SettingsProvider.KEY_MODULE_LOGGING,
        SettingsProvider.KEY_GPU_EFFECTS,SettingsProvider.KEY_DOCK_BLUR_HEIGHT,SettingsProvider.KEY_DOCK_BLUR_Y,SettingsProvider.KEY_MUSIC_ISLAND_EXPANSION,
        SettingsProvider.KEY_HAZE_ENABLED,SettingsProvider.KEY_BLUR_TRANSPARENCY,SettingsProvider.KEY_AUTO_EDGE_HIGHLIGHT,
        com.cosmod.launcherglass.util.AutoIconStyle.DETAILS,
        SettingsProvider.KEY_MUSIC_ISLAND_BLUR,SettingsProvider.KEY_MUSIC_ISLAND_GLOW,
        SettingsProvider.KEY_MUSIC_ISLAND_OUTER,SettingsProvider.KEY_MUSIC_ISLAND_CONTENT_X,SettingsProvider.KEY_MUSIC_ISLAND_CONTENT_Y,
        SettingsProvider.KEY_MUSIC_ISLAND_RADIUS,

        SettingsProvider.KEY_LIMIT_CLOSING_BLUR,
        SettingsProvider.KEY_DISABLE_EDGE_OPTIMIZATION,SettingsProvider.KEY_OPTIMIZE_MINI_ICONS,
        SettingsProvider.KEY_COLOR_ONLY_SMALL_FOLDER_ICONS,SettingsProvider.KEY_OPTIMIZE_FOLDER_RENDERING,
        SettingsProvider.KEY_LEGACY_GLASS_EDGE,
        SettingsProvider.KEY_SWIPE_LEAD,
        SettingsProvider.KEY_SMOOTH_SWIPE_LEAD)+
        SettingsProvider.APP_ANIMATION_SWITCHES+SettingsProvider.APP_ANIMATION_RANGES.keys+
        com.cosmod.launcherglass.util.AutoIconStyle.defaults.keys+com.cosmod.launcherglass.util.AutoIconStyle.switches.keys+
        SettingsProvider.KEY_AUTO_FOLDER_TINT+com.cosmod.launcherglass.util.LogoColor.ENABLED+
        com.cosmod.launcherglass.util.LogoColor.controls
    private val keys get()=SettingsDefaults.portable().keys-excluded-ModuleFeatures.keys.toSet()-
        com.cosmod.launcherglass.util.DesktopSizing.ranges.keys
    internal fun appearanceKeys():Set<String> = keys
    private fun store(context:Context)=context.getSharedPreferences(FILE,Context.MODE_PRIVATE)
    @Synchronized fun clearSaved(context:Context) {
        check(store(context).edit().clear().commit()) { "Could not clear wallpaper profiles" }
    }
    private fun snapshot(prefs:SharedPreferences)=prefs.all.filter {it.key in keys && (it.value is Int || it.value is Boolean)}.mapValues {it.value!!}
    private fun profileKey(identity:String)="profile:$identity"
    @Synchronized fun saveCurrent(context:Context,prefs:SharedPreferences) {
        val db=store(context);val id=db.getString(ACTIVE,null) ?: return
        check(db.edit().putString(profileKey(id),JSONObject(snapshot(prefs)).toString()).commit())
    }
    @Synchronized fun switchTo(context:Context,prefs:SharedPreferences,identity:String,label:String):Boolean {
        require(identity.length in 1..256 && label.length<=256)
        val db=store(context);val old=db.getString(ACTIVE,null)
        if(old==identity){db.edit().putString("label:$identity",label).apply();return false}
        val auto=prefs.getBoolean(ENABLED,true)
        val saved=if(auto)db.getString(profileKey(identity),null)?.let(::JSONObject)else null
        val restored = saved?.let(::readAppearance)
        val plan=WallpaperProfileSwitch.plan(old,identity,auto,snapshot(prefs),restored)
        // Persist the old appearance before applying any incoming values.
        val edit=db.edit()
        if(plan.savePrevious!=null && old!=null)edit.putString(profileKey(old),JSONObject(plan.savePrevious).toString())
        if(plan.saveNew!=null)edit.putString(profileKey(identity),JSONObject(plan.saveNew).toString())
        check(edit.putString(ACTIVE,identity).putString("label:$identity",label).commit())
        if(plan.restore!=null){
            val settings=prefs.edit()
            val schema=SettingsDefaults.portable()
            for(key in keys){
                val value=plan.restore[key]
                when {
                    value is Boolean && schema[key] is Boolean -> settings.putBoolean(key,value)
                    value is Int && schema[key] is Int -> settings.putInt(key,value)
                    else -> settings.remove(key) // Scoped absence continues to mean inheritance.
                }
            }
            check(settings.commit())
        }
        return plan.restore!=null
    }
    fun currentLabel(context:Context):String? {
        val db=store(context);val id=db.getString(ACTIVE,null) ?: return null
        return db.getString("label:$id",id)
    }
    fun count(context:Context)=store(context).all.keys.count {it.startsWith("profile:")}
    private fun readAppearance(json: JSONObject): Map<String, Any> =
        keys.mapNotNull { key -> json.opt(key)?.takeIf { it is Int || it is Boolean }?.let { key to it } }.toMap()
            .let { it+UnifiedIconSettings.migrate(it) }

}
