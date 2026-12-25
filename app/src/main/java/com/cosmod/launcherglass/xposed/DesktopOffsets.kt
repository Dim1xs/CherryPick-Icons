package com.cosmod.launcherglass.xposed

import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import com.cosmod.launcherglass.ui.SettingsProvider
import com.cosmod.launcherglass.util.DesktopSizing
import com.cosmod.launcherglass.bridge.HookCallback
import com.cosmod.launcherglass.bridge.HookRuntime
import com.cosmod.launcherglass.bridge.HookReflection
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import kotlin.math.roundToInt

/** Native layout bounds move; OEM animation translations and touch geometry remain native. */
internal object DesktopOffsets {
    private data class Applied(val view:WeakReference<View>,val delta:Int,val top:Int,val bottom:Int) {
        fun restore(){
            val target=view.get() ?: return
            // Keyguard and workspace reconfiguration may have replaced these bounds already.
            if(target.top==top && target.bottom==bottom)target.offsetTopAndBottom(-delta)
        }
    }
    private class DockLayout(val view:View,val desired:Int,val previous:Int,var laidOut:Boolean=false)
    private val dockLayouts=ThreadLocal<DockLayout?>()
    private val dockOffsets=WeakHashMap<View,Applied>()
    private val roots=WeakHashMap<View,List<Applied>>()
    @Volatile private var offsets=DesktopSizing.positions.associateWith {0}
    @Volatile private var enabled=true
    fun load(bundle:Bundle) {
        val next=DesktopSizing.positions.associateWith {bundle.getInt(it,0).coerceIn(-120,120)}
        val active=bundle.getBoolean(SettingsProvider.KEY_ENABLED,true)
        val changed=offsets!=next || enabled!=active
        offsets=next;enabled=active
        if(changed){
            val views=synchronized(roots){roots.keys.toList()}
            views.forEach {view -> view.post {view.requestLayout()}}
        }
    }
    fun onUnlocked(window:View) {
        if(!enabled || offsets.values.all { it==0 })return
        val views=synchronized(roots){roots.keys.toList()}
        views.filter {it.isAttachedToWindow && it.rootView===window}.forEach {it.requestLayout()}
    }
    @Suppress("DiscouragedApi")
    fun find(root:View,name:String):View? {
        val id=root.resources.getIdentifier(name,"id",root.context.packageName)
        return if(id==0)null else root.findViewById<View>(id)
    }
    fun install(loader:ClassLoader) {
        // OEM spring drops calculate absolute Y from DeviceProfile rather
        // than the laid-out hotseat. Apply the same desktop offset there.
        HookReflection.findClassIfExists("com.android.launcher3.OplusHotseat",loader)?.let {hotseat ->
            ModuleHooks.hookAllMethods(hotseat,"getFinalXY",object:HookCallback(){
                override fun afterHookedMethod(param:MethodHookParam){
                    val view=param.thisObject as? View ?: return
                    if(!enabled || param.hasThrowable() || !DesktopSizing.layoutAllowed(view.resources.configuration))return
                    val delta=(offsets.getValue(DesktopSizing.DOCK_Y)*view.resources.displayMetrics.density).roundToInt()
                    when(val xy=param.args.getOrNull(1)){
                        is FloatArray->if(xy.size>=2)xy[1]=xy[1]+delta.toFloat()
                        is IntArray->if(xy.size>=2)xy[1]+=delta
                    }
                }
            })
            ModuleHooks.hookAllMethods(hotseat,"getFinalDestRect",object:HookCallback(){
                override fun afterHookedMethod(param:MethodHookParam){
                    if(!enabled || param.hasThrowable())return
                    val rect=param.args.firstOrNull() as? android.graphics.Rect ?: return
                    val child=param.args.getOrNull(1) as? View ?: return
                    if(!DesktopSizing.layoutAllowed(child.resources.configuration))return
                    val bounds=android.graphics.Rect()
                    try {HookReflection.callMethod(child,"getWorkspaceVisualDragBounds",bounds)}catch(_:Throwable){return}
                    if(!bounds.isEmpty)rect.set(bounds)
                }
            })
        }
        var owner:Class<*>?=HookReflection.findClassIfExists("com.android.launcher3.OplusDragLayer",loader)
            ?: HookReflection.findClassIfExists("com.android.launcher3.dragndrop.DragLayer",loader)
        val signature=arrayOf(Boolean::class.javaPrimitiveType,Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,Int::class.javaPrimitiveType,Int::class.javaPrimitiveType)
        while(owner!=null){
            val method=owner.declaredMethods.firstOrNull {it.name=="onLayout" && it.parameterTypes.contentEquals(signature)}
            if(method!=null){
                val layout=View::class.java.getDeclaredMethod("layout",Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,Int::class.javaPrimitiveType,Int::class.javaPrimitiveType)
                HookRuntime.hookMethod(layout,object:HookCallback(){
                    override fun beforeHookedMethod(param:MethodHookParam){
                        val dock=dockLayouts.get() ?: return
                        if(param.thisObject!==dock.view)return
                        param.args[1]=(param.args[1] as Int)+dock.desired
                        param.args[3]=(param.args[3] as Int)+dock.desired
                        dock.laidOut=true
                    }
                },java.util.function.BooleanSupplier {dockLayouts.get()!=null})
                HookRuntime.hookMethod(method,object:HookCallback(){
                    override fun beforeHookedMethod(param:MethodHookParam){
                        val root=param.thisObject as? View ?: return
                        param.setObjectExtra("previousDockLayout",dockLayouts.get())
                        val dock=find(root,"hotseat")
                        val desired=if(enabled && DesktopSizing.layoutAllowed(root.resources.configuration))
                            (offsets.getValue(DesktopSizing.DOCK_Y)*root.resources.displayMetrics.density).roundToInt() else 0
                        dockLayouts.set(dock?.let {view ->
                            val previous=dockOffsets[view]?.takeIf {view.top==it.top && view.bottom==it.bottom}
                            DockLayout(view,desired,previous?.delta ?: 0)
                        })
                        // Undo before OEM layout, even when it retains some child bounds.
                        val previous=synchronized(roots){roots.put(root,emptyList())}.orEmpty()
                        previous.forEach(Applied::restore)
                    }
                    override fun afterHookedMethod(param:MethodHookParam){
                        val dock=dockLayouts.get()
                        dockLayouts.set(param.getObjectExtra("previousDockLayout") as? DockLayout)
                        if(param.hasThrowable())return
                        if(dock!=null){
                            // Some OEM passes skip unchanged children.
                            if(!dock.laidOut) dock.view.offsetTopAndBottom(dock.desired-dock.previous)
                            dockOffsets[dock.view]=Applied(WeakReference(dock.view),dock.desired,dock.view.top,dock.view.bottom)
                        }
                        val root=param.thisObject as? ViewGroup ?: return
                        if(!enabled || !DesktopSizing.layoutAllowed(root.resources.configuration))return
                        val requested=offsets
                        if(requested.values.all {it==0})return
                        val density=root.resources.displayMetrics.density
                        val targets=listOf("workspace" to DesktopSizing.GRID_Y,
                            "page_indicator" to DesktopSizing.INDICATOR_Y).mapNotNull {(id,key) ->
                            find(root,id)?.let {it to (requested.getValue(key)*density).roundToInt()}
                        }
                        val applied=targets.map {(view,desired) ->
                            // An indicator nested under workspace must keep its own offset.
                            var inherited=0;var parent=view.parent as? View
                            while(parent!=null && parent!==root){
                                val ancestor=parent
                                val target=targets.firstOrNull {it.first===ancestor}
                                if(target!=null){inherited=target.second;break}
                                parent=ancestor.parent as? View
                            }
                            val delta=desired-inherited
                            view.offsetTopAndBottom(delta)
                            Applied(WeakReference(view),delta,view.top,view.bottom)
                        }
                        synchronized(roots){roots[root]=applied}
                    }
                })
                return
            }
            owner=owner.superclass
        }
    }
}
