import * as loader from '/fallback-loader.js'
import * as http from '/http.js'

const { inject, ref, onMounted } = await loader.vue()
const icons = {
    AutoDisconnect:20,AutoBucket:4,AutoFish:8,AutoTotem:30,AutoDrop:31,ContainerButtons:26,
    AutoEat:18,AntiRespawnReset:25,AutoCraft:24,AutoAttack:19,BreachSwap:3,Schematica:6,
    AutoHotbar:15,AutoTool:13,SpearRange:7,AutoStunner:12,BlockESP:4,EntityESP:27,
    ProjectilePath:7,LightLevel:2,EndCityChunks:6,EntityOwner:27,FreeCam:11,NewChunks:24,
    EntityTitle:23,KillAura:19,ElytraHack:29,FlyHack:29,HitboxSize:4,AimAssist:7,
    FullBright:2,ArmorOverlay:3,ShulkerTooltip:4,AdvancedTooltips:5,ExplorationMiniMap:6,
    DeathCoordinates:17,Fog:8,Zoom:9,Performance:16,WorldMarkers:17,HellenicCape:29,
    KeyBindingScripts:15,StatusOverlay:10,EventsScripting:23,Tps:12,Profiles:27,Core:13,
    UserName:27,ContainerSummary:26,ChatUtilities:28,LockInputs:15,WorldDownload:6,Reset:21
}
function symbol(m) {
    const n=icons[m.component]
    if (n===undefined) return null
    return {maskPosition:(n%8)*100/7+'% '+Math.floor(n/8)*100/3+'%'}
}
export function createComponent(template) {
    return {
        template,
        setup() {
            const library=inject('library')
            const meta=ref({})
            onMounted(async()=>{
                try {meta.value=await http.get('/assets/hellenicclient/menu/meta.json')} catch {}
            })
            return {...library,meta,symbol}
        }
    }
}
