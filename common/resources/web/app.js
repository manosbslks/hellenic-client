import * as loader from '/fallback-loader.js'
import * as http from '/http.js'
import { modules } from '/modules.js'
import { getComponent } from '/components/Loader.js'

const { createApp, ref, computed, provide, onMounted, watch } = await loader.vue()
const groups = [
    ['all','All modules','M3 3h7v7H3z M14 3h7v7h-7z M3 14h7v7H3z M14 14h7v7h-7z'],
    ['active','Active','M2 12h5l3-9 4 18 3-9h5'],
    ['favorites','Favorites','m12 2 3.1 6.4 7 1-5.1 5 1.2 7-6.2-3.3-6.2 3.3 1.2-7-5.1-5 7-1z'],
    ['automation','Automation','M12 3v3 M12 18v3 M3 12h3 M18 12h3 M5 5l3 3 M16 16l3 3 M5 19l3-3 M16 8l3-3 M18 12a6 6 0 1 1-12 0 6 6 0 1 1 12 0 M14 12a2 2 0 1 1-4 0 2 2 0 1 1 4 0'],
    ['esp','ESP','M2 12Q12 -3 22 12Q12 27 2 12Z M15 12a3 3 0 1 1-6 0 3 3 0 1 1 6 0'],
    ['hacks','Hacks','M14 2 4 14h7l-1 8 10-12h-7z'],
    ['visuals','Visuals','M10 3Q11 12 19 13 11 14 10 22 9 14 1 13 9 12 10 3Z M19 2v6 M16 5h6'],
    ['scripting','Scripting','m7 6-6 6 6 6 M17 6l6 6-6 6 M14 3l-4 18'],
    ['utility','Utility','M3 6h4m4 0h10 M3 12h10m4 0h4 M3 18h4m4 0h10 M7 4h4v4H7z M13 10h4v4h-4z M7 16h4v4H7z']
].map(([id,name,icon])=>({id,name,icon,href:id==='all'?'#/':'#/group/'+id}))

const routes = new Map(modules.all.filter(m=>m.path).map(m=>['#/'+m.path,m]))
const savedKey = 'hellenic.favorites'
const error = ref('')
function report() { error.value='Could not load or save settings. Check the game connection.' }
const app = createApp({
    components: { Library: getComponent('Main') },
    setup() {
        const hash=ref(location.hash), drawer=ref(false), query=ref(''), box=ref(null)
        const user=ref('Player'), info=ref({}), statuses=ref({}), connected=ref(null), revision=ref(0)
        const current=computed(()=>routes.get(hash.value))
        const section=computed(()=>groups.find(g=>g.href===hash.value) || groups[0])
        const selected=computed(()=>current.value?.group || section.value.id)
        const groupName=id=>groups.find(g=>g.id===id)?.name
        const saved=ref([])
        try {
            const values=JSON.parse(localStorage.getItem(savedKey))
            if(Array.isArray(values)) saved.value=values.filter(v=>typeof v==='string')
        } catch {}
        function favorite(m) {
            const key=m.component
            saved.value=saved.value.includes(key)?saved.value.filter(x=>x!==key):[...saved.value,key]
            try {localStorage.setItem(savedKey,JSON.stringify(saved.value))} catch {}
        }
        const matches=(m,id)=>id==='all' || id===m.group ||
            (id==='active' && statuses.value[m.component]) ||
            (id==='favorites' && saved.value.includes(m.component))
        const count=id=>modules.all.filter(m=>matches(m,id)).length
        const sort=ref('active')
        const results=computed(()=>{
            const words=query.value.trim().toLowerCase().split(/\s+/)
            return modules.all.filter(m=>matches(m,words[0]?'all':section.value.id) &&
                words.every(w=>[m.name,m.group,...m.tags].some(t=>t.toLowerCase().includes(w))))
                .sort((a,b)=>sort.value==='alpha'?a.name.localeCompare(b.name):
                    sort.value==='active'?Number(!!statuses.value[b.component])-Number(!!statuses.value[a.component]):0)
        })
        function reset() {query.value='';drawer.value=false}
        function find() {
            if(query.value && location.hash!=='#/') location.hash='#/'
            window.scrollTo(0,0)
        }
        function openFirst() {
            const m=results.value[0]
            if(m?.path){location.hash='#/'+m.path;box.value.blur()}
            else m?.onClick?.()
        }
        let request=0, syncTimer
        async function refresh() {
            const token=++request
            try {
                const state=await http.get('/api/modules-status')
                if(token!==request)return
                statuses.value=state
                connected.value=true
            } catch { if(token===request)connected.value=false }
        }
        async function connect(){
            await refresh()
            try {
                const [name,data]=await Promise.all([http.getText('/api/user'),http.get('/api/general-information')])
                user.value=name || 'Player'
                info.value=data
            } catch {connected.value=false}
        }
        function retry(){error.value='';revision.value++;connect()}
        window.addEventListener('hashchange',()=>{
            hash.value=location.hash
            if(hash.value!=='#/')query.value=''
            drawer.value=false
            error.value=''
            window.scrollTo(0,0)
            refresh()
        })
        window.addEventListener('keydown',e=>{
            if(e.key==='Escape')drawer.value=false
            if((e.ctrlKey||e.metaKey) && e.key.toLowerCase()==='k' && !e.target.closest?.('.monaco-editor')){
                e.preventDefault();box.value.focus();box.value.select()
            }
        })
        window.addEventListener('hellenic-saved',()=>{clearTimeout(syncTimer);syncTimer=setTimeout(refresh,220)})
        window.addEventListener('hellenic-failed',report)
        window.addEventListener('unhandledrejection', event=>{
            if(current.value && (event.reason?.code || event.reason?.name==='TypeError')) report()
        })
        window.addEventListener('focus',refresh)
        watch([current,user],()=>{document.title=(current.value?.name || user.value)+' | Hellenic Client'},{immediate:true})
        onMounted(()=>{
            connect()
            setInterval(()=>{if(!document.hidden)refresh()},10000)
        })
        const state={sort,groups,section,results,count,statuses,groupName,query,info,saved,favorite,reset}
        provide('library',state)
        return {...state,selected,user,drawer,connected,box,current,find,openFirst,refresh:connect,error,retry,revision}
    }
})
app.config.errorHandler=(e)=>{console.error(e);report()}
app.mount('#vue-app')
