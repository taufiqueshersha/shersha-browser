package com.shersha.browser

object OfflineGame {
    fun buildHtml(retryUrl: String): String {
        val safeUrl = retryUrl.replace("'", "").replace(34.toChar().toString(), "").replace("<", "").replace(">", "")
        return "" +
            "<!DOCTYPE html><html><head><meta charset='utf-8'>" +
            "<meta name='viewport' content='width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no'>" +
            "<title>Shersha Lion Runner</title>" +
            "<style>" +
            "*{box-sizing:border-box;user-select:none;-webkit-user-select:none;}" +
            "body{margin:0;background:#0F111A;color:#F4F6FA;font-family:sans-serif;overflow:hidden;display:flex;flex-direction:column;height:100vh;}" +
            ".hdr{display:flex;justify-content:space-between;align-items:center;padding:12px 16px;background:#181B28;border-bottom:1px solid #2C3147;}" +
            ".brand{font-weight:800;font-size:15px;color:#FF5500;letter-spacing:0.5px;}" +
            ".sub{font-size:11px;color:#9AA3B2;margin-top:2px;}" +
            ".btn{background:#FF5500;color:#fff;border:none;padding:8px 14px;border-radius:10px;font-weight:700;font-size:12px;}" +
            ".btn2{background:#222638;color:#F4F6FA;border:1px solid #2C3147;padding:8px 12px;border-radius:10px;font-weight:600;font-size:12px;margin-right:6px;}" +
            ".hud{display:flex;justify-content:space-between;padding:10px 18px;font-size:13px;font-weight:700;color:#9AA3B2;}" +
            ".hud span b{color:#F4F6FA;}" +
            "#wrap{position:relative;flex:1;display:flex;align-items:center;justify-content:center;}" +
            "canvas{width:100%;height:100%;display:block;touch-action:none;}" +
            "#overlay{position:absolute;inset:0;display:flex;flex-direction:column;align-items:center;justify-content:center;background:rgba(15,17,26,0.72);text-align:center;padding:20px;}" +
            ".title{font-size:24px;font-weight:800;color:#FF5500;margin-bottom:6px;}" +
            ".desc{font-size:13px;color:#9AA3B2;margin-bottom:18px;max-width:300px;line-height:1.4;}" +
            "</style></head><body>" +
            "<div class='hdr'><div><div class='brand'>SHERSHA LION RUNNER</div><div class='sub'>No Internet • Offline Arcade</div></div>" +
            "<div><button class='btn2' id='sndBtn'>Sound: ON</button>" +
            (if (safeUrl.startsWith("http")) "<button class='btn' onclick='location.href=\'$safeUrl\''>Retry</button>" else "") +
            "</div></div>" +
            "<div class='hud'><span>SCORE: <b id='sc'>0</b></span><span>BEST: <b id='hi'>0</b></span><span>SPEED: <b id='sp'>1.0x</b></span></div>" +
            "<div id='wrap'><canvas id='c'></canvas>" +
            "<div id='overlay'><div class='title' id='ovTitle'>Internet Disconnected</div>" +
            "<div class='desc' id='ovDesc'>Tap screen to Jump &amp; Double-Jump. Swipe down to Slide. Collect orange Shield Coins (+50)!</div>" +
            "<button class='btn' id='startBtn' style='padding:12px 28px;font-size:15px;'>TAP TO PLAY</button></div></div>" +
            "<script>" +
            "var cv=document.getElementById('c'),ctx=cv.getContext('2d');" +
            "var W=0,H=0,GY=0;function resize(){W=cv.width=cv.parentElement.clientWidth;H=cv.height=cv.parentElement.clientHeight;GY=Math.floor(H*0.76);}resize();window.onresize=resize;" +
            "var hi=parseInt(localStorage.getItem('shersha_hi')||'0',10)||0;document.getElementById('hi').textContent=hi;" +
            "var sndOn=true,ac=null;function beep(f,d,t){if(!sndOn)return;try{if(!ac)ac=new(window.AudioContext||window.webkitAudioContext)();var o=ac.createOscillator(),g=ac.createGain();o.type=t||'triangle';o.frequency.value=f;g.gain.setValueAtTime(0.08,ac.currentTime);g.gain.exponentialRampToValueAtTime(0.001,ac.currentTime+d);o.connect(g);g.connect(ac.destination);o.start();o.stop(ac.currentTime+d);}catch(e){}}" +
            "document.getElementById('sndBtn').onclick=function(){sndOn=!sndOn;this.textContent='Sound: '+(sndOn?'ON':'OFF');};" +
            "var running=false,score=0,speed=6.2,frame=0,obs=[],coins=[],stars=[];" +
            "for(var i=0;i<36;i++)stars.push({x:Math.random()*900,y:Math.random()*380,r:Math.random()*1.8+0.6,s:Math.random()*0.6+0.2});" +
            "var lion={x:70,y:0,vy:0,w:42,h:44,jumps:0,duck:false,duckT:0};" +
            "function reset(){score=0;speed=6.2;frame=0;obs=[];coins=[];lion.y=GY-lion.h;lion.vy=0;lion.jumps=0;lion.duck=false;running=true;document.getElementById('overlay').style.display='none';}" +
            "function jump(){if(!running){reset();return;}if(lion.jumps<2){lion.vy=-13.2;lion.jumps++;lion.duck=false;beep(lion.jumps===1?420:620,0.12,'triangle');}}" +
            "function slide(){if(!running)return;if(lion.y<GY-lion.h){lion.vy=14;}else{lion.duck=true;lion.duckT=28;}}" +
            "document.getElementById('startBtn').onclick=reset;" +
            "var ty0=0;cv.addEventListener('touchstart',function(e){ty0=e.touches[0].clientY;jump();},{passive:true});" +
            "cv.addEventListener('touchmove',function(e){if(e.touches[0].clientY-ty0>38)slide();},{passive:true});" +
            "cv.addEventListener('mousedown',jump);window.onkeydown=function(e){if(e.code==='Space'||e.code==='ArrowUp')jump();if(e.code==='ArrowDown')slide();};" +
            "function drawLion(x,y,w,h){" +
            "  ctx.save();ctx.translate(x,y);" +
            "  ctx.fillStyle='#FF5500';ctx.beginPath();ctx.arc(w*0.62,h*0.36,h*0.34,0,Math.PI*2);ctx.fill();" +
            "  ctx.fillStyle='#FFB74D';ctx.beginPath();ctx.roundRect(w*0.08,h*0.34,w*0.56,h*0.44,8);ctx.fill();" +
            "  ctx.beginPath();ctx.arc(w*0.64,h*0.36,h*0.24,0,Math.PI*2);ctx.fill();" +
            "  ctx.fillStyle='#0F111A';ctx.beginPath();ctx.arc(w*0.72,h*0.32,3,0,Math.PI*2);ctx.fill();" +
            "  var leg=running?Math.sin(frame*0.35)*6:0;ctx.fillStyle='#FF8A00';" +
            "  ctx.fillRect(w*0.16,h*0.74,7,h*0.24+leg);ctx.fillRect(w*0.44,h*0.74,7,h*0.24-leg);" +
            "  ctx.restore();" +
            "}" +
            "function loop(){" +
            "  requestAnimationFrame(loop);ctx.fillStyle='#0F111A';ctx.fillRect(0,0,W,H);" +
            "  ctx.fillStyle='rgba(124,77,255,0.45)';stars.forEach(function(s){s.x-=s.s*(running?speed*0.18:0.2);if(s.x<0)s.x=W;ctx.beginPath();ctx.arc(s.x%W,s.y%(GY-20),s.r,0,Math.PI*2);ctx.fill();});" +
            "  ctx.strokeStyle='#FF5500';ctx.lineWidth=2;ctx.beginPath();ctx.moveTo(0,GY);ctx.lineTo(W,GY);ctx.stroke();" +
            "  ctx.fillStyle='#181B28';ctx.fillRect(0,GY+2,W,H-GY);" +
            "  if(running){" +
            "    frame++;score+=0.18;speed=Math.min(15.5,6.2+score*0.0045);" +
            "    if(lion.duck){lion.duckT--;if(lion.duckT<=0)lion.duck=false;}" +
            "    var curH=lion.duck?26:44;lion.vy+=0.72;lion.y+=lion.vy;" +
            "    if(lion.y>=GY-curH){lion.y=GY-curH;lion.vy=0;lion.jumps=0;}" +
            "    if(frame%Math.max(46,Math.floor(92-speed*3))===0){" +
            "      var fly=Math.random()<0.28&&score>40;" +
            "      obs.push({x:W+20,y:fly?GY-68:GY-38,w:fly?34:24,h:fly?24:38,fly:fly});" +
            "    }" +
            "    if(frame%115===0){coins.push({x:W+20,y:GY-70-Math.random()*55,r:11});}" +
            "    for(var i=obs.length-1;i>=0;i--){" +
            "      var o=obs[i];o.x-=speed;" +
            "      ctx.fillStyle=o.fly?'#7C4DFF':'#FF5252';ctx.beginPath();ctx.roundRect(o.x,o.y,o.w,o.h,6);ctx.fill();" +
            "      if(lion.x+8<o.x+o.w-4&&lion.x+lion.w-8>o.x+4&&lion.y+6<o.y+o.h-4&&lion.y+curH-4>o.y+4){" +
            "        running=false;beep(140,0.28,'sawtooth');" +
            "        var scInt=Math.floor(score);if(scInt>hi){hi=scInt;localStorage.setItem('shersha_hi',hi);document.getElementById('hi').textContent=hi;}" +
            "        document.getElementById('ovTitle').textContent='Game Over • Score '+scInt;" +
            "        document.getElementById('ovDesc').textContent='Best Score: '+hi+' • Tap below to play again!';" +
            "        document.getElementById('startBtn').textContent='PLAY AGAIN';" +
            "        document.getElementById('overlay').style.display='flex';" +
            "      }" +
            "      if(o.x<-60)obs.splice(i,1);" +
            "    }" +
            "    for(var j=coins.length-1;j>=0;j--){" +
            "      var c=coins[j];c.x-=speed;" +
            "      ctx.fillStyle='#FF5500';ctx.beginPath();ctx.arc(c.x,c.y,c.r,0,Math.PI*2);ctx.fill();" +
            "      ctx.fillStyle='#fff';ctx.font='bold 10px sans-serif';ctx.textAlign='center';ctx.fillText('+',c.x,c.y+3.5);" +
            "      if(Math.hypot((lion.x+20)-c.x,(lion.y+curH/2)-c.y)<26){score+=50;beep(880,0.1,'sine');coins.splice(j,1);}" +
            "      else if(c.x<-30)coins.splice(j,1);" +
            "    }" +
            "    document.getElementById('sc').textContent=Math.floor(score);" +
            "    document.getElementById('sp').textContent=(speed/6.2).toFixed(1)+'x';" +
            "  }" +
            "  drawLion(lion.x,lion.y,lion.w,lion.duck?26:44);" +
            "}" +
            "lion.y=GY-lion.h;loop();" +
            "</script></body></html>"
    }
}
