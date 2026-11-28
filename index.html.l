<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="UTF-8">
<meta name="viewport" content="width=device-width, initial-scale=1.0">
<meta name="theme-color" content="#080b14">
<title>Nexora Video</title>
<style>
*{box-sizing:border-box}
body{margin:0;background:#080b14;color:white;font-family:Arial,sans-serif}
header{height:65px;background:#101625;display:flex;align-items:center;justify-content:space-between;padding:0 18px;position:sticky;top:0;z-index:10;gap:12px}
.logo{font-size:23px;font-weight:900;color:#39a5ff;white-space:nowrap}
.logo span{color:white}
button{cursor:pointer;border:0}
.search{background:#202a3c;color:white;border:1px solid #34445e;border-radius:25px;padding:11px;width:35%;max-width:380px}
.create{background:#167de0;color:white;padding:11px 16px;border-radius:20px;font-weight:bold;white-space:nowrap}
.layout{display:flex;min-height:calc(100vh - 65px)}
aside{width:190px;background:#0e1421;padding:22px 12px;flex-shrink:0}
nav button{display:block;width:100%;text-align:left;background:transparent;color:#c7d1e0;padding:15px;border-radius:10px;font-size:15px;margin-bottom:5px}
nav button:hover,nav button.active{background:#172b46;color:#48adff}
main{padding:22px;flex:1;min-width:0}
h2{margin-top:10px}
.categories{display:flex;gap:9px;overflow-x:auto;margin:20px 0}
.categories button{background:#1a2435;color:white;padding:10px 17px;border-radius:20px;white-space:nowrap}
.categories button.active{background:#1685ef}
.grid{display:grid;grid-template-columns:repeat(auto-fill,minmax(230px,1fr));gap:22px}
.video{cursor:pointer}
.thumb{height:145px;border-radius:13px;display:flex;align-items:center;justify-content:center;font-size:45px;position:relative}
.thumb small{position:absolute;bottom:9px;right:9px;background:#000b;padding:5px 8px;border-radius:5px;font-size:11px}
.t1{background:linear-gradient(135deg,#092c59,#168bba)}
.t2{background:linear-gradient(135deg,#48216f,#d14d83)}
.t3{background:linear-gradient(135deg,#172b39,#4d9a65)}
.t4{background:linear-gradient(135deg,#71351c,#e4a13d)}
.t5{background:linear-gradient(135deg,#18214f,#6577d9)}
.t6{background:linear-gradient(135deg,#3a1720,#b83b50)}
.video h3{font-size:15px;margin:10px 0 5px}
.muted{font-size:12px;color:#91a1b8}
.section{display:none}
.section.active{display:block}
.shorts{display:flex;gap:15px;overflow-x:auto;padding-bottom:15px}
.short{min-width:180px;height:320px;border-radius:15px;display:flex;align-items:end;padding:15px;background:linear-gradient(145deg,#153b76,#8a39a7)}
.short:nth-child(2){background:linear-gradient(145deg,#153d39,#d07832)}
.short:nth-child(3){background:linear-gradient(145deg,#311c59,#c04471)}
.short:nth-child(4){background:linear-gradient(145deg,#142c4c,#277f9a)}
.short div{font-weight:bold}
footer{display:none}
@media(max-width:650px){
aside{display:none}
main{padding:15px}
header{padding:0 10px;gap:8px}
.logo{font-size:18px}
.search{width:42%;font-size:12px}
.create{padding:10px;font-size:12px}
.grid{grid-template-columns:repeat(2,minmax(0,1fr));gap:13px}
.thumb{height:110px}
.video h3{font-size:13px}
footer{display:flex;position:fixed;bottom:0;left:0;right:0;background:#101625;justify-content:space-around;padding:12px 3px;z-index:10}
footer button{background:none;color:#c7d1e0;font-size:12px}
main{padding-bottom:75px}
}
</style>
</head>
<body>
<header>
<div class="logo">NEXORA <span>VIDEO</span></div>
<input class="search" id="search" placeholder="Search videos..." aria-label="Search videos" oninput="searchVideos()">
<button class="create" onclick="alert('Video uploading will be added in a later development stage!')">＋ Create</button>
</header>
<div class="layout">
<aside><nav>
<button class="active" onclick="show('home',this)">⌂ Home</button>
<button onclick="show('shorts',this)">▶ Shorts</button>
<button onclick="comingSoon('Subscriptions')">▣ Subscriptions</button>
<button onclick="comingSoon('Library')">▤ Library</button>
<button onclick="comingSoon('Profile')">● My Profile</button>
</nav></aside>
<main>
<section id="home" class="section active">
<h2>Explore videos</h2>
<div class="categories">
<button class="active">All</button><button>Gaming</button><button>Music</button>
<button>Entertainment</button><button>Education</button><button>Motivation</button>
</div>
<div class="grid" id="videos">
<div class="video" data-title="epic gaming adventures"><div class="thumb t1">🎮<small>12:45</small></div><h3>Epic Gaming Adventures</h3><div class="muted">Nexora Gaming • Featured</div></div>
<div class="video" data-title="never give up motivation"><div class="thumb t2">🔥<small>08:21</small></div><h3>Never Give Up On Your Dreams</h3><div class="muted">Motivation Hub • Featured</div></div>
<div class="video" data-title="amazing nature and travel"><div class="thumb t3">🌄<small>15:30</small></div><h3>Explore The Beautiful World</h3><div class="muted">Travel World • Featured</div></div>
<div class="video" data-title="music and entertainment"><div class="thumb t4">🎵<small>04:12</small></div><h3>Music That Moves You</h3><div class="muted">Music Zone • Featured</div></div>
<div class="video" data-title="technology and future"><div class="thumb t5">🚀<small>10:05</small></div><h3>The Future Of Technology</h3><div class="muted">Tech Central • Featured</div></div>
<div class="video" data-title="funny moments entertainment"><div class="thumb t6">😂<small>06:18</small></div><h3>Funny Moments Compilation</h3><div class="muted">Fun Central • Featured</div></div>
</div>
</section>
<section id="shorts" class="section">
<h2>⚡ Nexora Shorts</h2><p class="muted">Quick videos. Endless entertainment.</p>
<div class="shorts">
<div class="short"><div>🔥<br>Stay motivated<br><small>Short video</small></div></div>
<div class="short"><div>🎮<br>Gaming moments<br><small>Short video</small></div></div>
<div class="short"><div>🎵<br>Music vibes<br><small>Short video</small></div></div>
<div class="short"><div>🌍<br>Explore more<br><small>Short video</small></div></div>
</div>
</section>
</main>
</div>
<footer>
<button onclick="show('home')">⌂<br>Home</button>
<button onclick="show('shorts')">▶<br>Shorts</button>
<button onclick="comingSoon('Video uploads')">＋<br>Create</button>
<button onclick="comingSoon('Subscriptions')">▣<br>Following</button>
<button onclick="comingSoon('Profile')">●<br>Profile</button>
</footer>
<script>
function show(id,btn){
 document.querySelectorAll('.section').forEach(s=>s.classList.remove('active'));
 document.getElementById(id).classList.add('active');
 document.querySelectorAll('nav button').forEach(b=>b.classList.remove('active'));
 if(btn)btn.classList.add('active');
}
function searchVideos(){
 const q=document.getElementById('search').value.toLowerCase();
 document.querySelectorAll('.video').forEach(v=>{
  v.style.display=v.dataset.title.includes(q)?'block':'none';
 });
}
function comingSoon(feature){alert(feature+' will be added in a later development stage.');}
</script>
</body>
</html>
