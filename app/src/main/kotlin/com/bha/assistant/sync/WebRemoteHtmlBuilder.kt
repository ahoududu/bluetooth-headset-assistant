package com.bha.assistant.sync

/**
 * 为局域网服务根目录 `GET /` 生成零外部依赖、自适应手机与电脑浏览器的单页 HTML5 Web 遥控台。
 */
object WebRemoteHtmlBuilder {

    private fun escapeHtml(raw: String): String = buildString(raw.length) {
        for (ch in raw) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(ch)
            }
        }
    }

    fun buildHtml(deviceName: String, appVersion: String): String {
        val safeName = escapeHtml(deviceName)
        val safeVersion = escapeHtml(appVersion)
        return """
<!doctype html>
<html lang="zh-CN">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1" />
<title>蓝牙耳机助手 · Web 遥控台 ($safeName)</title>
<style>
  :root { color-scheme: dark; --bg:#070b12; --card:#101826; --pill:#1b2638; --accent:#38bdf8; --accent2:#22c55e; --text:#f1f5f9; --muted:#94a3b8; }
  body { margin:0; font-family:-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,sans-serif; background:var(--bg); color:var(--text); padding:16px; }
  .wrap { max-width:740px; margin:0 auto; display:grid; gap:14px; }
  .card { background:var(--card); border:1px solid #1e293b; border-radius:16px; padding:16px; }
  .h1 { font-size:18px; font-weight:700; display:flex; justify-content:space-between; align-items:center; gap:8px; }
  .badge { font-size:12px; color:var(--accent); background:#0c4a6e66; padding:4px 10px; border-radius:999px; font-family:monospace; }
  .sub { font-size:13px; color:var(--muted); margin-top:6px; line-height:1.5; }
  .title { font-size:14px; font-weight:600; margin:0 0 10px 0; color:#cbd5e1; }
  .grid { display:grid; grid-template-columns:repeat(auto-fill,minmax(130px,1fr)); gap:8px; }
  button { border:0; border-radius:11px; padding:11px 10px; background:var(--pill); color:var(--text); font-size:13px; font-weight:600; cursor:pointer; transition:.15s; }
  button:active { transform:scale(.96); }
  button.primary { background:#0284c7; color:#fff; }
  button.ok { background:#0f766e; color:#fff; }
  textarea { width:100%; box-sizing:border-box; min-height:110px; background:#090f19; color:#e2e8f0; border:1px solid #334155; border-radius:10px; padding:10px; font-family:monospace; font-size:12px; }
  .toast { font-size:12px; color:var(--accent); min-height:18px; margin-top:8px; }
</style>
</head>
<body>
<div class="wrap">
  <div class="card">
    <div class="h1">
      <span>🎧 $safeName</span>
      <span class="badge" id="ver">v$safeVersion</span>
    </div>
    <div class="sub" id="status">正在连接设备实时状态…</div>
  </div>

  <div class="card">
    <p class="title">大屏频谱与桌面摆台控制</p>
    <div class="grid">
      <button class="primary" onclick="sendCmd('PREV_EFFECT')">⬅ 上一特效</button>
      <button class="primary" onclick="sendCmd('NEXT_EFFECT')">➡ 下一特效</button>
      <button onclick="sendCmd('CYCLE_PALETTE')">🎨 切换配色</button>
      <button onclick="sendCmd('TOGGLE_SOLO')">🔲 单效独奏</button>
      <button onclick="sendCmd('TOGGLE_FULLSCREEN')">⛶ 全屏/退出</button>
      <button onclick="sendCmd('TOGGLE_CLOCK')">🕒 时钟屏保</button>
      <button onclick="sendCmd('TOGGLE_NOW_PLAYING')">♪ 歌名进度</button>
      <button onclick="sendCmd('TOGGLE_MINIMAL')">✨ 简洁模式</button>
      <button onclick="sendCmd('TOGGLE_DEMO')">〰 演示信号</button>
      <button class="primary" onclick="sendCmd('TOGGLE_CAROUSEL')">🔄 幻灯轮播</button>
    </div>
  </div>

  <div class="card">
    <p class="title">播放器切歌与工作台预置快切</p>
    <div class="grid">
      <button class="ok" onclick="sendCmd('MEDIA_PREV')">⏮ 上一首</button>
      <button class="ok" onclick="sendCmd('MEDIA_PLAY_PAUSE')">⏯ 播放/暂停</button>
      <button class="ok" onclick="sendCmd('MEDIA_NEXT')">⏭ 下一首</button>
      <button onclick="sendCmd('APPLY_PRESET','rainbow_showcase')">🌈 彩虹特效</button>
      <button onclick="sendCmd('APPLY_PRESET','fountain_fireworks')">⛲ 音乐喷泉</button>
      <button onclick="sendCmd('APPLY_PRESET','chladni_ink_art')">❄ 克拉尼水墨</button>
      <button onclick="sendCmd('APPLY_PRESET','agsl_liquid_art')">💠 AGSL 极光</button>
    </div>
  </div>

  <div class="card">
    <p class="title">蓝牙编码与 AudioFX 调音遥控</p>
    <div class="grid">
      <button class="ok" onclick="sendCmd('CODEC_HIRES')">Hi-Res 音质</button>
      <button onclick="sendCmd('CODEC_LOW_LATENCY')">游戏低延迟</button>
      <button onclick="sendCmd('CODEC_SAFE_48K')">安全 48k</button>
      <button onclick="sendCmd('TOGGLE_EQ')">EQ 总开关</button>
      <button onclick="sendCmd('TOGGLE_AB')">A/B 原声盲听</button>
      <button onclick="sendCmd('VOL_DOWN')">🔉 音量 -8%</button>
      <button onclick="sendCmd('VOL_UP')">🔊 音量 +8%</button>
    </div>
    <div class="toast" id="msg"></div>
  </div>

  <div class="card">
    <p class="title">远程下发 AutoEQ / Wavelet 参数化调音</p>
    <textarea id="autoeq" placeholder="粘贴 Preamp / Filter ON PK Fc Gain Q 或 GraphicEQ: 文本，点击下方立即生效"></textarea>
    <div style="margin-top:8px;display:flex;gap:8px;">
      <button class="primary" style="flex:1" onclick="pushAutoEq()">上传并启用 PEQ 曲线</button>
    </div>
  </div>
</div>
<script>
async function refreshInfo(){
  try{
    const r = await fetch('/api/info');
    const j = await r.json();
    document.getElementById('ver').textContent = 'v' + (j.appVersion || '');
    document.getElementById('status').textContent =
      '活跃编码：' + (j.codecSummary || '未连耳机') +
      ' ｜ 当前特效：' + (j.activeEffectTitle || '默认') +
      (j.isFullscreen ? '（全屏中）' : '');
  }catch(e){}
}
async function sendCmd(action, arg=''){
  const el = document.getElementById('msg');
  try{
    const r = await fetch('/api/remote/command', {
      method:'POST',
      headers:{'Content-Type':'application/json'},
      body: JSON.stringify({action, arg})
    });
    const j = await r.json();
    el.textContent = (j.ok ? '✓ ' : '✗ ') + (j.message || action);
    refreshInfo();
  }catch(e){ el.textContent = '发送失败：' + e; }
}
async function pushAutoEq(){
  const txt = document.getElementById('autoeq').value;
  const el = document.getElementById('msg');
  try{
    const r = await fetch('/api/audiofx/autoeq', {
      method:'POST',
      headers:{'Content-Type':'text/plain;charset=utf-8'},
      body: txt
    });
    const t = await r.text();
    el.textContent = t;
  }catch(e){ el.textContent = '上传失败：' + e; }
}
refreshInfo();
setInterval(refreshInfo, 2500);
</script>
</body>
</html>
""".trimIndent()
    }
}
