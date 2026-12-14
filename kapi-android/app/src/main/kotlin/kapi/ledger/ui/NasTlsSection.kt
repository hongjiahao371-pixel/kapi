package kapi.ledger.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kapi.ledger.container
import kapi.ledger.sync.NasTlsTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl

@Composable internal fun NasTlsSection() {
 val context=LocalContext.current;val c=context.container;val source=runCatching {NasTlsTransport.origin(c.tokenStore.baseUrl)}.getOrNull() ?: return
 var active by remember(source){mutableStateOf(c.nasTlsTransport.config(source))}
 var target by remember(source){mutableStateOf(active?.target ?: source.toHttpUrl().newBuilder().scheme("https").port(8789).build().toString().trimEnd('/'))}
 var pem by remember{mutableStateOf("")};var verified by remember{mutableStateOf(false)};var busy by remember{mutableStateOf(false)};var message by remember{mutableStateOf<String?>(null)}
 val scope=rememberCoroutineScope()
 val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
  if(uri!=null)runCatching {context.contentResolver.openInputStream(uri)!!.use {input->java.io.ByteArrayOutputStream().apply { val buffer=ByteArray(4096); var total=0; while(true){val n=input.read(buffer);if(n<0)break;total+=n;require(total<=65536){"证书文件过大"};write(buffer,0,n)} }.toByteArray().also {require(it.size<=65536){"证书文件过大"}}.toString(Charsets.UTF_8)}}
   .onSuccess {pem=it;verified=false;message=null}.onFailure {message=it.message}
 }
 val cert=remember(pem){runCatching {NasTlsTransport.certificate(pem)}.getOrNull()}
 SettingsPanel(spacing=12.dp) {
  Text("安全传输",style=MaterialTheme.typography.titleMedium,color=Ink)
  Text(if(active!=null)"HTTPS 已启用 · ${active!!.target}" else "当前使用 ${source.toHttpUrl().scheme.uppercase()} 连接",color=if(active!=null)BrandDeep else InkSoft)
  Text("仅为当前 NAS 信任你选择的证书。启用后校验失败会停止同步，不会自动退回 HTTP；个人和家庭账本身份保持不变。",color=InkSoft,style=MaterialTheme.typography.bodySmall)
  FormField(target,{target=it},label={Text("NAS 的 HTTPS 地址")},singleLine=true,enabled=!busy,modifier=Modifier.fillMaxWidth())
  AppSecondaryButton(onClick={picker.launch(arrayOf("*/*"))},enabled=!busy,modifier=Modifier.fillMaxWidth()){Text("选择 NAS CA 证书")}
  if(cert!=null) {
   Text("证书指纹 SHA-256\n"+NasTlsTransport.fingerprint(cert),style=MaterialTheme.typography.bodySmall,color=InkSoft)
   Row {Checkbox(verified,{verified=it},enabled=!busy);Text("已与 NAS 终端或可信渠道提供的指纹核对一致",Modifier.padding(top=10.dp),style=MaterialTheme.typography.bodySmall,color=InkSoft)}
  } else if(pem.isNotBlank())Text("请选择有效的 NAS CA 证书（ca.crt），不要选择私钥。",color=ExpenseRed)
  AppPrimaryButton(onClick={busy=true;message=null;scope.launch {try {
   val config=NasTlsTransport.Config(source,target.trim().trimEnd('/'),pem)
   withContext(Dispatchers.IO){NasTlsTransport.probe(config);c.nasTlsTransport.install(config)}
   active=config;message="HTTPS 校验通过，后续个人及家庭同步将使用加密连接。"
  }catch(e:Exception){message=e.message ?: "HTTPS 未启用，原有连接未更改"}finally{busy=false}}},enabled=!busy&&verified&&cert!=null,modifier=Modifier.fillMaxWidth()){Text(if(busy)"校验中…" else "校验并启用 HTTPS")}
  message?.let {Text(it,color=InkSoft,style=MaterialTheme.typography.bodySmall)}
 }
}
