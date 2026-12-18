import {viewport} from './scene.js';

const $=id=>document.getElementById(id), dialog=document.querySelector('dialog');
const token=location.hash.slice(1)||'demo';
let config, scene, draft, last='', busy=false, done=false;
async function api(payload) {
    const response=await fetch('/api',{method:'POST',headers:{Authorization:'Bearer '+token},body:payload?JSON.stringify(payload):''});
    if(!response.ok) throw Error('工坊会话已失效，请从游戏重新打开');
    const data=await response.json();
    if(data.error) throw Error(data.error);
    return data;
}
function tell(text='') { $('notice').textContent=text; }
function point(key) {
    return [...$(key).querySelectorAll('input')].map(el=>/^-?\d+$/.test(el.value.trim())?Number(el.value):NaN);
}
function fields() {return {type:$('type').value,model:$('model').value,a:point('a'),b:point('b')};}
function sync() {
    const f=fields(),size=f.a.map((n,i)=>Math.abs(n-f.b[i])+1);
    $('extent').textContent=size.every(Number.isSafeInteger)?size.join(' × ')+' 格':'坐标无效';
    $('length').textContent=$('prompt').value.length+' / 600';
    const stale=last!==JSON.stringify(f)||!!$('prompt').value.trim();
    $('commit').disabled=busy||!draft||stale||done;
    $('download').disabled=!draft||busy;
    $('send').disabled=busy;
    $('reset').disabled=busy;
    $('send').querySelector('span').textContent=busy?'处理中':draft?'更新预览':'生成预览';
    document.querySelectorAll('input,select,textarea').forEach(el=>el.disabled=busy);
}
function messages() {
    const log=$('history');log.replaceChildren();
    for(const {prompt,reply} of draft?.history||[]) {
        const user=document.createElement('p'); user.className='user'; user.textContent=prompt;
        const response=document.createElement('div');response.className='reply';
        response.innerHTML='<b><i data-lucide="sparkles"></i></b><p></p>';
        response.firstChild.append(draft.model);
        response.lastChild.textContent=reply;
        log.append(user,response);
    }
    lucide.createIcons();log.scrollTop=log.scrollHeight;
}
async function preview(prompt) {
    if (busy) return;
    const f=fields();
    if(![...f.a,...f.b].every(Number.isSafeInteger)) return tell('请输入整数坐标');
    busy=true;sync();tell('正在生成预览…');
    try {
        const same=draft?.type===f.type;
        const next=await api({...f,action:'preview',revision:same&&!done?draft.revision:null,prompt});
        scene.show(next,!same || next.height!==draft.height || next.site.w!==draft.site.w || next.site.d!==draft.site.d);
        draft=next;done=false;last=JSON.stringify(f);
        $('name').textContent=draft.type;
        $('size').textContent=`${draft.site.w} × ${draft.height} × ${draft.site.d} 格`;
        $('blocks').textContent=draft.count.toLocaleString()+' 个方块';
        $('prompt').value='';messages();tell();
    } catch(e) {tell(e.message);} finally {busy=false;sync();}
}
function confirm(title,summary,label,callback) {
    $('question').textContent=title;$('summary').textContent=summary;
    $('approve').textContent=label;$('back').hidden=!callback;
    $('back').style.display=callback?'':'none';
    $('approve').onclick=()=>{dialog.close();callback?.();};dialog.showModal();
}
$('back').onclick=()=>dialog.close();
$('commit').onclick=()=>{
    if(config.demo) return confirm('当前为本地预览','尚未连接 Minecraft 世界。请在游戏内使用 /lccuc_build 打开工坊，再确认放置。','知道了');
    const {x,y,z}=draft.site;
    confirm('确认生成'+draft.type+'？',`${config.dimension}\n起始坐标：${x}, ${y}, ${z}\n共 ${draft.count} 个方块。仅在空地施工，生成后无法一键撤销。`,'确认生成',async()=>{
        busy=true;sync();tell('服务器施工中…');
        try {
            const result=await api({action:'commit',revision:draft.revision});
            done=true;tell(result.done);
        } catch(e) {tell(e.message);} finally {busy=false;sync();}
    });
};
$('download').onclick=()=>{
    const {revision,history,...data}=draft;
    const link=document.createElement('a');
    link.href=URL.createObjectURL(new Blob([JSON.stringify({...data,materials:config.materials})],{type:'application/json'}));
    link.download=draft.type+'-'+revision.slice(0,8)+'.json';link.click();setTimeout(()=>URL.revokeObjectURL(link.href),1000);
};
$('reset').onclick=()=>confirm('新建设计','清空当前方案和对话？选区和模型将保留。','新建',()=>{
    draft=null;last='';done=false;scene.clear();$('prompt').value='';messages();tell();
    $('name').textContent='建筑预览';$('blocks').textContent=$('size').textContent='';sync();$('prompt').focus();
});
function wide(value) {
    document.body.classList.toggle('wide',value);
    $('expand').innerHTML=value?'<i data-lucide="minimize"></i>':'<i data-lucide="maximize"></i>';lucide.createIcons();
}
$('expand').onclick=()=>wide(!document.body.classList.contains('wide'));
document.addEventListener('keydown',e=>{if(e.key==='Escape'&&!dialog.open) wide(false);});
document.querySelector('form').onsubmit=e=>{e.preventDefault();preview($('prompt').value.trim());};
$('prompt').onkeydown=e=>{if(e.key==='Enter'&&!e.isComposing&&!e.shiftKey){e.preventDefault();document.querySelector('form').requestSubmit();}};
async function init() {
    lucide.createIcons();
    config=await api();
    $('world').textContent=config.dimension;
    for(const key of ['a','b']) {
        const row=document.createElement('div');row.id=key;row.className='point';
        row.innerHTML='<b>'+key.toUpperCase()+'</b>';
        for(const [i,axis] of ['X','Y','Z'].entries()) {
            const label=document.createElement('label');
            label.innerHTML=`<span>${axis}</span><input aria-label="${key.toUpperCase()} ${axis}" maxlength="9" inputmode="numeric">`;
            label.lastChild.value=config[key][i];row.append(label);
        }
        $('points').append(row);
    }
    for(const key of ['type','model']) for(const value of config[key+'s']) $(key).add(new Option(value,value));
    document.querySelector('aside').oninput=()=>{tell();sync();};
    scene=viewport($('stage'),config.materials);
    // Opening a game session must not incur a model charge.
    $('model').value='本地规则';
    await preview(config.demo?'设计一座现代铁路车站，白色外墙搭配青色雨棚，加入大钟、采光天窗和广场绿化。':'生成铁路车站');
}
init().catch(e=>{tell('无法加载预览：'+e.message);$('send').disabled=true;});
