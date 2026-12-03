package com.aitv.launcher.growth

import android.content.Context
import com.aitv.launcher.Prefs
import fi.iki.elonen.NanoHTTPD
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/**
 * 家长端服务：电视上显示二维码，手机扫码后输入家长密码，
 * 可以按宠物批量补交最近 30 天的情况。
 */
class ParentGrowthServer(
    private val ctx: Context,
    private val port: Int,
    private val onSubmitted: (String) -> Unit
) : NanoHTTPD(port) {

    override fun serve(session: IHTTPSession): Response {
        return try {
            when {
                session.method == Method.GET && (session.uri == "/" || session.uri == "/index.html") ->
                    htmlResponse(html())

                session.method == Method.GET && session.uri == "/api/data" -> {
                    val pin = session.parameters["pin"]?.firstOrNull().orEmpty()
                    if (pin != Prefs.lockPin) {
                        json(ok = false, message = "家长密码不对")
                    } else {
                        jsonResponse(dataJson())
                    }
                }

                session.method == Method.POST && session.uri == "/api/save" -> handleSave(session)

                else -> newFixedLengthResponse(
                    Response.Status.NOT_FOUND,
                    "text/plain; charset=utf-8",
                    "Not found"
                )
            }
        } catch (t: Throwable) {
            json(ok = false, message = "服务出错：${t.message}")
        }
    }

    private fun handleSave(session: IHTTPSession): Response {
        val files = HashMap<String, String>()
        session.parseBody(files)
        val body = files["postData"].orEmpty()
        val json = runCatching { JSONObject(body) }.getOrNull()
            ?: return json(ok = false, message = "提交内容格式不对")
        if (json.optString("pin") != Prefs.lockPin) {
            return json(ok = false, message = "家长密码不对")
        }
        val petId = json.optString("petId")
        val pet = GrowthStore.pet(petId) ?: return json(ok = false, message = "宠物不存在")
        val days = json.optJSONArray("days") ?: JSONArray()
        val records = mutableListOf<DayRecord>()
        for (i in 0 until days.length()) {
            val item = days.optJSONObject(i) ?: continue
            val date = item.optString("date")
            if (!date.matches(Regex("\\d{4}-\\d{2}-\\d{2}"))) continue
            records.add(DayRecord(date).also { r ->
                r.school = item.optBoolean("school")
                r.homework = item.optBoolean("homework")
                r.sleep = item.optBoolean("sleep")
                r.wake = item.optBoolean("wake")
                r.brush = item.optBoolean("brush")
                r.examGood = item.optBoolean("exam")
                r.choreDone = item.optBoolean("chore")
                r.submitted = true
            })
        }
        if (records.isEmpty()) return json(ok = false, message = "没有勾选任何日期")
        GrowthStore.batchSubmit(pet.id, records)
        onSubmitted("${pet.name} · ${records.size} 天")
        return json(ok = true, message = "已提交 ${pet.name} 的 ${records.size} 天记录")
    }

    private fun dataJson(): String {
        val root = JSONObject()
        root.put("ok", true)
        root.put("today", GrowthStore.todayKey())
        root.put("semester", GrowthStore.semesterStart().toString())
        val petsArray = JSONArray()
        val today = LocalDate.now()
        GrowthStore.pets().forEach { pet ->
            val obj = JSONObject()
            obj.put("id", pet.id)
            obj.put("name", pet.name)
            obj.put("owner", pet.owner)
            obj.put("kind", pet.petKind.label)
            obj.put("chore", pet.chore)
            val days = JSONArray()
            for (i in 29 downTo 0) {
                val date = today.minusDays(i.toLong()).toString()
                val r = GrowthStore.record(pet.id, date)
                days.put(JSONObject().apply {
                    put("date", date)
                    put("submitted", r?.submitted ?: false)
                    put("school", r?.school ?: false)
                    put("homework", r?.homework ?: false)
                    put("sleep", r?.sleep ?: false)
                    put("wake", r?.wake ?: false)
                    put("brush", r?.brush ?: false)
                    put("exam", r?.examGood ?: false)
                    put("chore", r?.choreDone ?: false)
                })
            }
            obj.put("days", days)
            petsArray.put(obj)
        }
        root.put("pets", petsArray)
        return root.toString()
    }

    private fun htmlResponse(body: String): Response =
        newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", body).apply {
            addHeader("Cache-Control", "no-store")
        }

    private fun jsonResponse(body: String): Response =
        newFixedLengthResponse(Response.Status.OK, "application/json; charset=utf-8", body)

    private fun json(ok: Boolean, message: String): Response {
        val body = JSONObject().apply {
            put("ok", ok)
            put("message", message)
        }.toString()
        return jsonResponse(body)
    }

    private fun html(): String = """
<!DOCTYPE html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1">
<meta name="theme-color" content="#F6F1E7">
<title>成长 · 家长补交</title>
<style>
*{box-sizing:border-box;-webkit-tap-highlight-color:transparent}
body{margin:0;background:#F6F1E7;color:#23272E;font-family:-apple-system,BlinkMacSystemFont,"Segoe UI","PingFang SC","Microsoft YaHei",sans-serif;padding:18px 14px 40px}
h1{font-size:21px;margin:0 0 4px}
.sub{color:#5F6673;font-size:12px;line-height:1.6}
.card{background:#FFFDF8;border:1px solid #D8D0C0;border-radius:16px;padding:16px;margin-top:14px;box-shadow:0 8px 24px rgba(70,58,40,.07)}
label.f{display:block;font-size:13px;color:#5F6673;margin-bottom:8px}
input[type=tel]{width:100%;padding:13px;border:1px solid #D8D0C0;border-radius:12px;background:#FBF7EE;font-size:18px;letter-spacing:6px;text-align:center;color:#23272E}
.btn{display:block;width:100%;margin-top:12px;padding:13px;border:0;border-radius:12px;background:#2563EB;color:#fff;font-size:15px;font-weight:600}
.btn.ghost{background:#EDE6D8;color:#23272E;border:1px solid #D8D0C0}
.btn:disabled{opacity:.5}
.tabs{display:flex;gap:8px;overflow-x:auto;padding:2px}
.tab{flex:0 0 auto;padding:9px 14px;border-radius:999px;background:#EDE6D8;border:1px solid #D8D0C0;font-size:13px;color:#23272E}
.tab.on{background:#DCE8FF;border-color:#2563EB;color:#1D4ED8;font-weight:600}
.tab small{display:block;color:#5F6673;font-size:10px;font-weight:400}
.legend{display:flex;flex-wrap:wrap;gap:6px 10px;font-size:11px;color:#5F6673;margin:10px 0 6px}
.legend b{color:#23272E}
table{width:100%;border-collapse:collapse;font-size:11px;table-layout:fixed}
th{color:#5F6673;font-weight:500;padding:4px 1px;font-size:10px}
td{text-align:center;padding:3px 1px;border-top:1px solid #EFE7D8}
td.d{text-align:left;font-size:11px}
td.d label{display:flex;align-items:center;gap:4px}
tr.off td:not(.d){opacity:.35}
input[type=checkbox]{width:17px;height:17px;accent-color:#2563EB}
.tools{display:flex;gap:8px;margin-top:12px}
.tools .btn{margin-top:0}
.note{font-size:11px;color:#8A8578;line-height:1.6;margin-top:10px}
.ok{color:#1F7A4D}.err{color:#B42318}
.hidden{display:none}
</style>
</head>
<body>
<h1>成长 · 家长补交</h1>
<div class="sub">为每只宠物补交最近 30 天的情况。输入家长密码后即可修改，提交后电视端立即生效。</div>

<div id="login" class="card">
  <label class="f" for="pin">家长密码（4 位）</label>
  <input id="pin" type="tel" maxlength="4" inputmode="numeric" autocomplete="off" placeholder="••••">
  <button id="loginBtn" class="btn">进入</button>
  <div id="loginMsg" class="note"></div>
</div>

<div id="main" class="hidden">
  <div class="card">
    <div id="tabs" class="tabs"></div>
    <div id="chore" class="note"></div>
    <div class="legend">
      <span><b>勾选日期</b> 才会提交</span>
      <span><b>学</b> 上学</span>
      <span><b>业</b> 作业</span>
      <span><b>睡</b> 睡觉</span>
      <span><b>起</b> 起床</span>
      <span><b>刷</b> 刷牙</span>
      <span><b>考</b> 考试好</span>
      <span><b>粮</b> 做家务换粮</span>
    </div>
    <table>
      <thead><tr>
        <th style="width:34%">日期</th>
        <th>学</th><th>业</th><th>睡</th><th>起</th><th>刷</th><th>考</th><th>粮</th>
      </tr></thead>
      <tbody id="rows"></tbody>
    </table>
    <div class="tools">
      <button id="allBtn" class="btn ghost">全部按时</button>
      <button id="clearBtn" class="btn ghost">全部清空</button>
    </div>
    <button id="saveBtn" class="btn">保存这只宠物</button>
    <div id="saveMsg" class="note"></div>
    <div class="note">「全部按时」只会勾上学、作业、睡觉、起床、刷牙，考试和换粮请按实际情况勾选。取消勾选的日期不会删除已有记录。</div>
  </div>
  <div class="note">数据只保存在电视本机，不会上传到网络。</div>
</div>

<script>
var DATA = null;
var PIN = '';
var active = 0;
var WEEK = ['周日','周一','周二','周三','周四','周五','周六'];

function el(id){ return document.getElementById(id); }
function esc(s){ return String(s).replace(/[&<>"]/g, function(c){ return {'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;'}[c]; }); }

function loadData(pin){
  return fetch('/api/data?pin=' + encodeURIComponent(pin)).then(function(r){ return r.json(); });
}

function login(){
  var pin = el('pin').value.trim();
  if(!/^\d{4}$/.test(pin)){ el('loginMsg').className='note err'; el('loginMsg').textContent='请输入 4 位数字密码'; return; }
  el('loginMsg').textContent = '正在读取…';
  loadData(pin).then(function(res){
    if(!res.ok){ el('loginMsg').className='note err'; el('loginMsg').textContent = res.message || '密码不对'; return; }
    PIN = pin;
    try{ localStorage.setItem('growth_pin', pin); }catch(e){}
    DATA = res;
    el('login').classList.add('hidden');
    el('main').classList.remove('hidden');
    if(!DATA.pets || DATA.pets.length === 0){
      el('chore').textContent = '电视上还没有添加宠物，请先在「家长设置」里添加。';
      return;
    }
    renderTabs();
    renderTable();
  }).catch(function(){
    el('loginMsg').className='note err';
    el('loginMsg').textContent = '连不上电视，请确认手机和电视在同一个 Wi-Fi';
  });
}

function renderTabs(){
  var tabs = el('tabs');
  tabs.innerHTML = '';
  DATA.pets.forEach(function(p, i){
    var b = document.createElement('button');
    b.className = 'tab' + (i === active ? ' on' : '');
    b.innerHTML = esc(p.name) + '<small>' + esc(p.owner) + ' · ' + esc(p.kind) + '</small>';
    b.onclick = function(){ active = i; renderTabs(); renderTable(); el('saveMsg').textContent=''; };
    tabs.appendChild(b);
  });
}

function fmtDate(s){
  var p = s.split('-');
  var d = new Date(Number(p[0]), Number(p[1]) - 1, Number(p[2]));
  return Number(p[1]) + '月' + Number(p[2]) + '日 ' + WEEK[d.getDay()];
}

function renderTable(){
  var pet = DATA.pets[active];
  el('chore').textContent = '缺粮时孩子要做的事：' + pet.chore;
  var tbody = el('rows');
  tbody.innerHTML = '';
  pet.days.forEach(function(d, i){
    var tr = document.createElement('tr');
    tr.className = d.submitted ? '' : 'off';
    var td = document.createElement('td');
    td.className = 'd';
    var lab = document.createElement('label');
    var en = document.createElement('input');
    en.type = 'checkbox'; en.className = 'en'; en.checked = !!d.submitted;
    en.onchange = function(){ tr.className = en.checked ? '' : 'off'; };
    lab.appendChild(en);
    lab.appendChild(document.createTextNode(fmtDate(d.date)));
    td.appendChild(lab);
    tr.appendChild(td);
    [['school','学'],['homework','业'],['sleep','睡'],['wake','起'],['brush','刷'],['exam','考'],['chore','粮']].forEach(function(f){
      var cell = document.createElement('td');
      var box = document.createElement('input');
      box.type = 'checkbox'; box.checked = !!d[f[0]];
      box.setAttribute('data-k', f[0]);
      cell.appendChild(box);
      tr.appendChild(cell);
    });
    tbody.appendChild(tr);
  });
}

function forEachRow(fn){
  var trs = el('rows').querySelectorAll('tr');
  for(var i=0;i<trs.length;i++){ fn(trs[i]); }
}

el('allBtn').onclick = function(){
  forEachRow(function(tr){
    tr.querySelector('.en').checked = true;
    tr.className = '';
    var boxes = tr.querySelectorAll('input[data-k]');
    for(var j=0;j<boxes.length;j++){
      var k = boxes[j].getAttribute('data-k');
      if(k==='school'||k==='homework'||k==='sleep'||k==='wake'||k==='brush') boxes[j].checked = true;
    }
  });
};

el('clearBtn').onclick = function(){
  forEachRow(function(tr){
    tr.querySelector('.en').checked = false;
    tr.className = 'off';
    var boxes = tr.querySelectorAll('input[data-k]');
    for(var j=0;j<boxes.length;j++) boxes[j].checked = false;
  });
};

el('saveBtn').onclick = function(){
  var pet = DATA.pets[active];
  var out = [];
  var trs = el('rows').querySelectorAll('tr');
  for(var i=0;i<trs.length;i++){
    var tr = trs[i];
    if(!tr.querySelector('.en').checked) continue;
    var item = { date: pet.days[i].date };
    var boxes = tr.querySelectorAll('input[data-k]');
    for(var j=0;j<boxes.length;j++){
      item[boxes[j].getAttribute('data-k')] = boxes[j].checked;
    }
    out.push(item);
  }
  if(out.length === 0){ el('saveMsg').className='note err'; el('saveMsg').textContent='请至少勾选一天的「提交」'; return; }
  el('saveBtn').disabled = true;
  el('saveMsg').className = 'note';
  el('saveMsg').textContent = '正在保存…';
  fetch('/api/save', {
    method: 'POST',
    headers: {'Content-Type': 'application/json'},
    body: JSON.stringify({pin: PIN, petId: pet.id, days: out})
  }).then(function(r){ return r.json(); }).then(function(res){
    el('saveBtn').disabled = false;
    el('saveMsg').className = 'note ' + (res.ok ? 'ok' : 'err');
    el('saveMsg').textContent = res.message || (res.ok ? '已保存' : '保存失败');
    if(res.ok){ pet.days.forEach(function(d){ if(out.some(function(x){return x.date===d.date;})) d.submitted = true; }); }
  }).catch(function(){
    el('saveBtn').disabled = false;
    el('saveMsg').className = 'note err';
    el('saveMsg').textContent = '网络错误，请重试';
  });
};

el('loginBtn').onclick = login;
el('pin').addEventListener('keydown', function(e){ if(e.key === 'Enter') login(); });
var saved = '';
try{ saved = localStorage.getItem('growth_pin') || ''; }catch(e){}
if(saved){ el('pin').value = saved; }
</script>
</body>
</html>
        """.trimIndent()
}