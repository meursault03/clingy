// Coordinates in the approved 1536 × 1024 sheet. Keep the original ink and paper.
const sheet = new Image()
const canvas = document.querySelector('canvas')
const ctx = canvas.getContext('2d')
const control = document.querySelector('#motion')
const poses = [
  ['Hug', 1239, 740, [[1140,659,-.1,29],[1207,649,-.14,26]],
    [[1275,655,.27,23],[1331,670,.28,27]], [1184,688,.08]],
  ['Scarf', 262, 266, [[200,185,0,25],[263,185,0,26]], [], [277,202,.04]],
  ['Work', 716, 271, [[681,217,0,26],[747,216,0,28]], [], [764,239,.1]],
  ['Sleep', 1246, 288, [], [], [1195,300,-.42]],
  ['Stripes', 218, 744, [], [[248,657,-.12,25],[300,653,-.08,22]]],
  ['Study', 708, 754, [], [[682,685,.15,26],[735,692,.14,23]]]
]
let index = 0
const reduced = matchMedia('(prefers-reduced-motion: reduce)')
let playing = !reduced.matches
let frame

function blink(time, offset) {
  const phase = (time + offset) % 7100
  return Math.max(0, 1 - Math.min(Math.abs(phase-1750),Math.abs(phase-5120))/115)
}

function eyelid([x,y,angle,r], amount, cat) {
  if (!amount) return
  ctx.save()
  ctx.translate(x,y)
  ctx.rotate(angle)
  ctx.beginPath()
  ctx.rect(-r-2,-5,2*r+4,30*amount)
  ctx.clip()
  // Sample fur from the same sheet, leaving the lower arc as a sleepy lid.
  const [sx,sy] = cat ? [1102,626] : [1290,622]
  ctx.drawImage(sheet,sx,sy,52,22,-r-2,-5,2*r+4,30)
  ctx.restore()
  if (amount > .68) {
    ctx.save()
    ctx.translate(x,y)
    ctx.rotate(angle)
    ctx.strokeStyle = cat ? '#fff3de' : '#241e1c'
    ctx.lineWidth = 4
    ctx.beginPath()
    ctx.moveTo(-r+3,9)
    ctx.quadraticCurveTo(0,23,r-3,8)
    ctx.stroke()
    ctx.restore()
  }
}

function draw(time) {
  const [name,x,y,cats,dogs,whiskers] = poses[index]
  ctx.save()
  ctx.translate(280-x,220-y)
  ctx.fillStyle = "#fff6e5"
  ctx.fillRect(x-280,y-220,560,440)
  const halfWidth = [270,230,260,246,215,265][index]
  ctx.drawImage(sheet,x-halfWidth,y-220,2*halfWidth,440,x-halfWidth,y-220,2*halfWidth,440)
  ctx.lineCap='round'
  if (whiskers) {
    ctx.save()
    ctx.translate(...whiskers.slice(0,2))
    ctx.rotate(whiskers[2])
    ctx.lineWidth=4.5
    ctx.strokeStyle='#251f1c'
    ctx.beginPath()
    ctx.moveTo(0,0)
    ctx.quadraticCurveTo(27,-5, name==='Hug'?42:57,1)
    ctx.moveTo(1,9)
    ctx.quadraticCurveTo(27,10,name==='Hug'?38:52,21)
    ctx.stroke()
    ctx.restore()
  }
  cats.forEach(eye=>eyelid(eye,blink(time,0),true))
  dogs.forEach(eye=>eyelid(eye,blink(time,620),false))
  if (name==='Sleep' && time) {
    const p = time%3300/3300
    ctx.globalAlpha=Math.sin(Math.PI*p)**2
    ctx.strokeStyle='#251f1c'
    ctx.lineWidth=4
    for (let i=0;i<2;i++) {
      ctx.beginPath()
      ctx.arc(1350+i*19,175-p*22,18+i*10,-1.45,-.5)
      ctx.stroke()
    }
  }
  ctx.restore()
}
function restart() {
  cancelAnimationFrame(frame)
  control.textContent=playing?'Pause animation':'Play animation'
  const start=performance.now()
  function tick(now) {
    draw(now-start)
    if (playing && !document.hidden) frame=requestAnimationFrame(tick)
  }
  tick(start)
}
sheet.onload=()=>{
  poses.forEach(([name],i)=>{
    const button=document.createElement('button')
    button.textContent=name
    button.onclick=()=>{
      index=i
      canvas.setAttribute('aria-label',name)
      for (const b of document.querySelectorAll('nav button'))
        b.setAttribute('aria-pressed',String(b===button))
      restart()
    }
    document.querySelector('nav').append(button)
  })
  document.querySelector('nav button').click()
  control.onclick=()=>{playing=!playing;restart()}
  reduced.onchange=()=>{playing=!reduced.matches;restart()}
  document.onvisibilitychange=restart
}
sheet.src='../../references/poses.png'
