(()=>{
  const monitor=$("#monitor"), alert=$("#sync-alert"), audit=$("#audit"), modal=$("#repair-modal")
  let review=[],generation=0, working=false,choice=null
  const when=n=>n?stamp(n):"暂无记录"
  const bytes=n=>n<1048576?Math.round(n/1024)+" KB":(n/1048576).toFixed(1)+" MB"
  const button=(label,cmd,key="")=>'<button type="button" class="btn ghost" data-maintain="'+cmd+'" data-key="'+esc(key)+'">'+label+'</button>'
  const row=(title,meta,action)=>'<div class="signal"><div><b>'+esc(title)+'</b><small>'+esc(meta)+'</small></div>'+action+'</div>'
  const card=(title,body,meta="")=>'<div class="card panel insight"><h2>'+esc(title)+'</h2><p>'+esc(meta)+'</p>'+body+'</div>'
  const bar=(n)=>'<div class="track"><i style="width:'+Math.min(100,Math.max(0,n))+'%"></i></div>'
  const post=async(data)=>{
    const t=S.token
    const res=await fetch(apiPath("/v1/panel/maintain"),{method:"POST",headers:{"X-Panel-Token":t,"Content-Type":"application/json"},body:JSON.stringify(data)})
    if(!t||t!==S.token)throw Error("登录已变化")
    const v=await res.json().catch(()=>({}))
    if(!res.ok)throw Error(v.message||"当前操作受限，请核对空间和权限")
    return v
  }
  function drawStatus(x){
    const devices=x.devices||[]
    alert.hidden=!x.alerts.length
    alert.textContent=x.alerts.slice(0,2).join(" · ")+(x.alerts.length>2?" 等 "+x.alerts.length+" 项异常":"")
    if(S.tab!=="tools")return
    const root=!API_BASE
    const manage=root||x.shared&&!!x.devices
    const delayed=devices.filter(d=>d.pending>0).length
    const unseen=devices.filter(d=>d.pending==null).length
    monitor.innerHTML='<div class="monitor-head"><div><h2>同步健康中心</h2><small>'+esc(x.shared?"家庭共享空间":"个人空间")+' · '+esc(x.latest?"最近快照 "+when(x.latest):"暂无快照")+'</small></div>'+button("检查账本","check")+'</div>'+
      '<div class="metrics-lite"><div>同步进度<strong>'+x.seq+'</strong></div><div>待拉取设备<strong>'+(!x.devices?"—":delayed)+'</strong></div><div>日志占用<strong>'+bytes(x.bytes)+'</strong></div></div>'+
      devices.map(d=>row(d.name||"未命名设备","上传 "+when(d.push)+" · 拉取 "+when(d.pull)+" · "+d.id,
      '<div class="device-action"><span class="'+(d.problem?"warn":"")+'">'+esc(d.problem||(d.pending==null?"等待首次拉取":d.pending?"待下发 "+d.pending+" 项":"已下发"))+'</span>'+(manage?button("断开","revoke",d.id):"")+'</div>')).join("")+
      '<p>按设备最后一次拉取返回的进度估算。手机离线时未上传的修改和设备落盘状态不可见。'+(unseen?unseen+" 台设备暂无有效进度。":"")+'</p>'+
      (manage&&x.redundant?row("可整理 "+x.redundant+" 份旧记录","保留最新状态、删除标记和重试编号",button("整理日志","compact")):"")
  }
  async function status(){
    const n=++generation,t=S.token
    if(!t)return
    try{const x=await api("/v1/panel/monitor");if(t===S.token&&n===generation)drawStatus(x)}
    catch(e){if(t===S.token&&n===generation){alert.hidden=false;alert.textContent="同步状态暂不可用，请检查 NAS 连接"}}
  }
  function snapshots(items){
    $("#backup-list").innerHTML=items.map((x,i)=>row(when(x.created_at),bytes(x.size),button("预览恢复","preview",x.name))).join("")
  }
  function confirmAction(title,info,label,data){
    choice=data
    $("#repair-title").textContent=title;$("#repair-info").textContent=info
    $("#repair-confirm").textContent=label
    modal.showModal();$("#repair-cancel").focus()
  }
  async function action(c,k){
    if(c==="check"){
      const session=S.token
      const x=await api("/v1/panel/monitor",{inspect:1})
      if(!session||session!==S.token)return
      review=x.findings
      const explain=t=>[t.direction==="INCOME"?"收入":"支出",money(t.amount),stamp(t.at)+":"+String(new Date(t.at).getSeconds()).padStart(2,"0"),t.account,t.source,t.note,"编号末尾 "+t.id.slice(-8)].filter(Boolean).join(" · ")
      audit.innerHTML='<h3>已检查 '+x.transactions+' 笔流水 · '+x.count+' 项待核对</h3><p>同交易号或同账户同秒同商户同金额仅作提示。默认保留全部，最多显示 50 项。</p>'+
      review.map((f,i)=>f.pair?'<section class="review-pair"><h4>'+esc(f.message)+'</h4>'+f.pair.map((t,n)=>row(t.merchant||"未命名",explain(t),'<div>'+button("详情","open",t.id)+button("移除这笔","remove",i+"-"+n)+'</div>')).join("")+'</section>':row(f.message,f.id,button("查看","open",f.id))).join("")+
      ((x.archived||[]).length?'<h3>已归档账户 · 历史流水保留</h3>'+x.archived.map(f=>row(f.message,"不再用于新账单",button("查看","open",f.id))).join(""):"")
    }else if(c==="remove"){
      const [i,n]=k.split("-").map(Number),f=review[i],t=f.pair[n],keep=f.pair[1-n]
      const brief=r=>[r.merchant,money(r.amount),stamp(r.at)+":"+String(new Date(r.at).getSeconds()).padStart(2,"0"),r.account,r.source,r.note,"编号末尾 "+r.id.slice(-8)].filter(Boolean).join(" · ")
      confirmAction("确认只移除这一笔？","移除 · "+brief(t)+"\n\n保留 · "+brief(keep)+"\n\n会先备份，再将删除同步至其他设备。","确认移除",{action:"review-remove",id:t.id,keep:keep.id,revision:f.revision})
    }else if(c==="open"){await openRow(k)}
    else if(c==="compact")confirmAction("整理同步日志","历史快照会被精简。保留当前账本、同步进度与去重信息。","整理",{action:c})
    else if(c==="revoke")confirmAction("断开这台设备？","将撤销设备 "+k+" 在当前空间的连接。手机上的账单不会删除。个人和家庭连接独立，若设备遗失，请分别断开两处连接。","确认断开",{action:c,device:k})
    else if(c==="preview"){
      const p=await post({action:c,name:k})
      const changed=p.added+p.changed+p.removed
      confirmAction("恢复预览 · "+k.slice(5,13),"从进度 "+p.current+" 恢复到快照 "+p.from+" 的内容。新增或恢复 "+p.added+" 项，修改 "+p.changed+" 项，移除 "+p.removed+" 项。"+(p.skipped?"跳过 "+p.skipped+" 项非本人流水或共享配置。":"")+(changed?"个人空间包含账单和同步的账户、分类等数据，不改变设备配对。请先让设备完成同步。恢复前会自动备份，可通过该快照回滚。":"没有可恢复的差异。"),changed?"确认恢复":"关闭",changed?{action:"restore",name:k,revision:p.revision}:null)
    }else if(c==="apply"&&choice){
      const data=choice;choice=null
      const r=await post(data)
      $("#maintenance-note").textContent=data.action==="review-remove"?"已移除 1 笔，保留对照记录。":r.undo?"恢复完成。可预览恢复前的快照进行回滚。":r.freed!=null?"已释放 "+bytes(r.freed):"设备已断开"
      if(r.undo){$("#maintenance-note").insertAdjacentHTML("beforeend",button("预览回滚","preview",r.undo));audit.replaceChildren()}
      if(data.action==="revoke")$("#pair-code").textContent="— — —"
      await loadAll()
      if(data.action==="review-remove")await action("check")
    }
  }
  function invoke(c,k){
    if(working||!S.token)return
    working=true
    action(c,k).catch(e=>{reportError(e);$("#maintenance-note").textContent=e.message}).finally(()=>{working=false})
  }
  $("#repair-cancel").onclick=()=>modal.close()
  $("#repair-confirm").onclick=()=>{modal.close();invoke("apply")}
  $("#view-tools").addEventListener("click",e=>{const b=e.target.closest("[data-maintain]");if(b)invoke(b.dataset.maintain,b.dataset.key)})
  async function stats(id){
    const month=(S.filter.to||monthEnd()).slice(0,7)
    const x=await api("/v1/panel/insights",{...S.filter,month})
    if(id!==S.loadId)return
    const scale=Math.max(...x.members.map(v=>v.value),1)
    const members=x.members.map(v=>row(v.name,v.count+" 笔",'<strong>'+money(v.value)+'</strong>')+bar(100*v.value/scale)).join("")
    const budgets=x.budgets.map(v=>row(v.name,"支出 "+money(v.value)+" / "+money(v.limit),
        '<b class="'+(v.value>v.limit?"warn":"")+'">'+(v.value>v.limit?"超出 ":"剩余 ")+money(Math.abs(v.limit-v.value))+'</b>')+bar(100*v.value/Math.max(v.limit,1))).join("")
    $("#insights").innerHTML=(x.shared?card("家庭成员净支出",members||"当前筛选范围没有支出","按记账人汇总，已关联的退款抵扣原记账人支出。"):"")+
        card(month+" 预算",budgets||"在手机设置月度预算并同步后查看。","按筛选结束月和所选账本统计整月，扣除退款并排除不计预算的流水。")
  }
  async function history(id){
    const a=await api("/v1/panel/history")
    if(id!==S.loadId)return
    const target=$("#asset-history")
    target.innerHTML='<div class="monitor-head"><h2>资产趋势</h2><select id="trend-account" aria-label="选择趋势账户"><option value="">净资产</option>'+
        S.assetOptions.filter(v=>a.some(d=>d.balances[v.id]!=null)).map(v=>'<option value="'+esc(v.id)+'">'+esc(v.name)+'</option>').join("")+'</select></div><div id="trend-chart"></div>'
    const select=$("#trend-account")
    function redraw(){
      const coverage=new Set(a.slice(-30).map(d=>Object.keys(d.balances).sort().join("|")))
      const points=a.slice(-30).map(d=>({x:d.day,y:select.value?d.balances[select.value]:d.net})).filter(d=>Number.isFinite(d.y))
      const last=points.at(-1),first=points[0]
      const box=$("#trend-chart")
      if(!last){box.textContent="等待首次自动快照，已有账本不回填历史估值。";return}
      const lo=Math.min(...points.map(d=>d.y)),hi=Math.max(...points.map(d=>d.y))
      const coords=points.map((d,i)=>[points.length===1?300:6+588*i/(points.length-1),hi===lo?52:94-84*(d.y-lo)/(hi-lo)])
      box.innerHTML='<div class="trend-total">'+money(last.y)+'</div><small>'+esc(last.x)+(points.length>1?(!select.value&&coverage.size>1?" · 期间计入账户有变化":" · 较首日 "+money(last.y-first.y)):" · 首次采样")+'</small>'+
       '<svg class="curve" viewBox="0 0 600 105" preserveAspectRatio="none" role="img" aria-label="资产趋势"><polyline fill="none" stroke="currentColor" stroke-width="3" vector-effect="non-scaling-stroke" points="'+coords.map(p=>p.join(",")).join(" ")+'"/>'+coords.map((p,i)=>'<circle cx="'+p[0]+'" cy="'+p[1]+'" r="3" fill="currentColor"><title>'+esc(points[i].x)+" "+money(points[i].y)+'</title></circle>').join("")+'</svg>'+
       '<small>'+esc(first.x)+" — "+esc(last.x)+' · 最近 30 个采样日，每小时更新当天估值。仅含可估值且计入净资产的人民币账户。</small>'
    }
    select.onchange=redraw;redraw()
  }
  function clear(){
    generation++;choice=null;review=[];modal.close();alert.hidden=true
    for(const e of [audit,monitor,$("#insights"),$("#asset-history"),$("#maintenance-note"),$("#backup-list")])e.replaceChildren()
  }
  window.SyncCenter={status,snapshots,stats,history,clear}
  fetch("/v1/android/release",{credentials:"omit",cache:"no-store"}).then(r=>r.json()).then(v=>{
    if(v.available)$("#apk-version").textContent=v.release.version
  }).catch(()=>{})
  if(S.token)status()
  setInterval(()=>{if(S.token&&!document.hidden)status()},60000)
})()
