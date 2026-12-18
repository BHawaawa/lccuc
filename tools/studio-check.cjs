const {chromium}=require('../browser-service/node_modules/playwright');
const assert=require('node:assert/strict');
const path=require('node:path');
(async()=>{
    const browser=await chromium.launch({executablePath:process.env.CHROME || path.resolve('build/local-browser-test/config/lccuc-browser/runtime/browsers/chromium-1200/chrome-win64/chrome.exe'),args:['--enable-unsafe-swiftshader']});
    try {
        const page=await browser.newPage({viewport:{width:1440,height:900}});
        page.on('pageerror',console.error);
        page.on('console',m=>{if (m.type()==='error') console.error(m.text());});
        await page.goto('http://127.0.0.1:18769/#demo');
        await page.waitForFunction(()=>document.querySelector('#blocks').textContent || document.querySelector('#notice').textContent.startsWith('无法'));
        console.log(await page.locator('body').innerText());
        const pixels=()=>page.locator('canvas').evaluate(canvas=>{
            const gl=canvas.getContext('webgl2'),w=canvas.width,h=canvas.height,bytes=new Uint8Array(w*h*4);
            gl.readPixels(0,0,w,h,gl.RGBA,gl.UNSIGNED_BYTE,bytes);
            let hash=0,n=0,left=w,right=0,top=h,bottom=0;
            for(let i=0;i<w*h;i+=3) {
                hash=(hash*31+bytes[4*i])|0;
                if(bytes[4*i]<145){n++;left=Math.min(left,i%w);right=Math.max(right,i%w);top=Math.min(top,Math.floor(i/w));bottom=Math.max(bottom,Math.floor(i/w));}
            }
            return {hash,n,left,right,top,bottom,w,h};
        });
        for(const [width,height] of [[1440,900],[390,844]]) {
            await page.setViewportSize({width,height});
            await page.locator('#fit').click();
            await page.screenshot({path:`build/studio-${width}.png`,fullPage:true});
            const a=await pixels();console.log(a);
            assert(a.n>300 && a.left>0 && a.right<a.w-1 && a.top>0 && a.bottom<a.h-1);
            await page.mouse.move(a.w/2,60+a.h/2);await page.mouse.down();
            await page.mouse.move(a.w/2+80,60+a.h/2+20,{steps:3});await page.mouse.up();
            assert.notEqual(a.hash,(await pixels()).hash);
            await page.locator('#in').click();assert.equal(await page.locator('#zoom').innerText(),'120%');
        }
        await page.locator('#type').selectOption('居民楼');
        await page.locator('#prompt').fill('三层，红色，去掉绿化');
        assert(await page.locator('#commit').isDisabled());
        await page.locator('#send').click();
        await page.getByText(/3 层居民楼/).waitFor({timeout:5000});
        await page.locator('#prompt').fill('加一层');await page.locator('#send').click();
        await page.getByText(/4 层居民楼/).waitFor({timeout:5000});
        await page.locator('#commit').click();await page.locator('dialog[open]').waitFor();
        console.log('UI checks passed');
    } finally {await browser.close();}
})().catch(e=>{console.error(e);process.exitCode=1;});
