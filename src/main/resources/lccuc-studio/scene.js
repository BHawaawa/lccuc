import * as T from './three.module.min.js';
import { OrbitControls } from './OrbitControls.js';

const colors = {
    smooth_quartz:0xf6f6ef,light_gray_concrete:0xb4bfca,polished_deepslate:0x394355,light_blue_stained_glass:0x65c2eb,
    cyan_concrete:0x009caa,sea_lantern:0xffecad,stripped_spruce_wood:0x7a4a2b,oak_planks:0xdc994b,moss_block:0x639e37,
    lime_terracotta:0x90bc3a,yellow_concrete:0xffc331,bricks:0xc67059,red_concrete:0xed4733,blue_concrete:0x3461cc,
    black_concrete:0x182431,sandstone:0xffdf9d,stone_bricks:0x999a99,green_concrete:0x248347,orange_concrete:0xff8124,
    purple_concrete:0x9652de,gray_concrete:0x616776,white_concrete:0xffffff
};

export function viewport(stage, materials) {
    const renderer = new T.WebGLRenderer({antialias:true, preserveDrawingBuffer:true});
    renderer.setPixelRatio(Math.min(devicePixelRatio,2));
    renderer.shadowMap.enabled=true;
    renderer.shadowMap.type=T.PCFSoftShadowMap;
    stage.prepend(renderer.domElement);
    const scene=new T.Scene(), camera=new T.OrthographicCamera(-1,1,1,-1,.1,800);
    scene.background=new T.Color(0xecf2f8);
    const controls=new OrbitControls(camera,renderer.domElement);
    controls.minZoom=.25; controls.maxZoom=6; controls.maxPolarAngle=Math.PI*.64;
    const sun=new T.DirectionalLight(0xfff6e3,2.35);
    sun.position.set(-42,70,38); sun.castShadow=true;
    Object.assign(sun.shadow.camera,{left:-60,right:60,top:60,bottom:-60,near:.1,far:200});
    sun.shadow.mapSize.set(2048,2048); sun.shadow.normalBias=.055; sun.shadow.bias=-.0001;
    scene.add(sun,new T.HemisphereLight(0xf3f9ff,0xc4dbff,1.65));
    const grid=new T.GridHelper(500,250,0xaabdd0,0xb9cede);
    grid.material.transparent=true; grid.material.opacity=.43;
    const ground=new T.Mesh(new T.PlaneGeometry(500,500),new T.ShadowMaterial({opacity:.18,color:0x1d3453}));
    ground.rotation.x=-Math.PI/2; ground.receiveShadow=true; ground.position.y=-.02;
    scene.add(grid,ground);
    const cube=new T.BoxGeometry(.993,.993,.993);
    const solid=new T.MeshStandardMaterial({roughness:.86});
    const glass=new T.MeshStandardMaterial({transparent:true,opacity:.69,roughness:.24,metalness:.1});
    const meshes=[];
    let w=41,h=12,d=29,mode='orbit';
    function draw() {
        document.querySelector('#zoom').value=Math.round(camera.zoom*100)+'%';
        renderer.render(scene,camera);
    }
    function resize() {
        const width=stage.clientWidth,height=stage.clientHeight;
        if (!width || !height) return;
        const aspect=width/height, wide=mode==='orbit'?w*.86+d*.52:w;
        const high=mode==='top'?d:mode==='front'?h:h*.87+(w*.52+d*.86)*.47;
        const span=Math.max(wide/aspect/.84,high/Math.max(.45,Math.min(.77,1-136/height)));
        Object.assign(camera,{left:-span*aspect/2,right:span*aspect/2,top:span/2,bottom:-span/2});
        camera.updateProjectionMatrix();
        renderer.setSize(width,height,false); draw();
    }
    function view(name) {
        mode=name;
        document.querySelectorAll('[data-view]').forEach(b=>b.classList.toggle('active',b.dataset.view===name));
        controls.target.set(0,name==='orbit'?h*.34:h*.5,0);
        camera.position.set(...(name==='orbit'?[78,81,130]:name==='top'?[0,165,.001]:[0,0,165])).add(controls.target);
        camera.zoom=1; controls.update(); resize();
    }
    function clear() {
        for (const m of meshes) {scene.remove(m);m.dispose();}
        meshes.length=0; draw();
    }
    function show(plan, reset) {
        clear();
        const cells=atob(plan.cells);
        w=plan.site.w; h=plan.height; d=plan.site.d;
        const blocks=[[],[]];
        for (let i=0;i<cells.length;i++) {
            const id=cells.charCodeAt(i);
            if (!id) continue;
            const x=i%w,y=Math.floor(i/(w*d)),z=Math.floor(i/w)%d;
            if (x>0 && x<w-1 && y>0 && y<h-1 && z>0 && z<d-1 &&
                [-1,1,-w,w,-w*d,w*d].every(o=>cells[i+o]===cells[i])) continue;
            const name=materials[id];
            blocks[Number(name==='light_blue_stained_glass')].push({x,y,z,name});
        }
        blocks.forEach((list,index)=>{
            if (!list.length) return;
            const mesh=new T.InstancedMesh(cube,index?glass:solid,list.length);
            mesh.castShadow=!index;mesh.receiveShadow=true;
            const matrix=new T.Matrix4(),color=new T.Color();
            list.forEach(({x,y,z,name},i)=>{
                const noise=Math.sin(x*133.47+y*74.7+z*19.71);
                const variation=name==='moss_block'?.24:index?.12:.044;
                mesh.setMatrixAt(i,matrix.makeTranslation(x+.5-w/2,y+.5,z+.5-d/2));
                mesh.setColorAt(i,color.setHex(colors[name]).multiplyScalar(1+variation*noise));
            });
            meshes.push(mesh);scene.add(mesh);
        });
        grid.position.y=ground.position.y+.01;
        if (reset) view('orbit'); else resize();
    }
    controls.addEventListener('change',draw);
    controls.addEventListener('start',()=>{if(mode!=='orbit') {
        mode='orbit';document.querySelectorAll('[data-view]').forEach(b=>b.classList.toggle('active',b.dataset.view===mode));
    }});
    document.querySelectorAll('[data-view]').forEach(b=>b.onclick=()=>view(b.dataset.view));
    document.querySelector('#grid').onclick=e=>{grid.visible=!grid.visible;e.currentTarget.classList.toggle('active',grid.visible);draw();};
    document.querySelector('#fit').onclick=()=>view('orbit');
    for(const id of ['in','out']) document.querySelector('#'+id).onclick=()=>{
        camera.zoom=T.MathUtils.clamp(camera.zoom*(id==='in'?1.2:1/1.2),.25,6);camera.updateProjectionMatrix();draw();
    };
    new ResizeObserver(resize).observe(stage);
    view('orbit');
    return {show,clear};
}
