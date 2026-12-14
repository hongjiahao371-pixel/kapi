package kapi.ledger.auto;

import android.app.Activity;
import android.app.UiAutomation;
import android.os.SystemClock;
import android.content.Context;
import android.view.accessibility.AccessibilityNodeInfo;
import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;

/** Java-only driver: no ABI dependency on app Kotlin facades or Compose lambda types. */
public class ServiceHealthReleaseUiTest {
    private final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
    private UiAutomation automation;
    private UiAutomation ui() {
        if(automation == null) automation = InstrumentationRegistry.getInstrumentation()
            .getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
        return automation;
    }
    private void walk(AccessibilityNodeInfo n, List<AccessibilityNodeInfo> out) {
        if(n.isVisibleToUser()) out.add(n);
        for(int i=0;i<n.getChildCount();i++){AccessibilityNodeInfo c=n.getChild(i);if(c!=null)walk(c,out);}
    }
    private List<AccessibilityNodeInfo> nodes() {
        ui().clearCache();List<AccessibilityNodeInfo> out = new ArrayList<>();
        AccessibilityNodeInfo root=ui().getRootInActiveWindow();if(root!=null)walk(root,out);return out;
    }
    private AccessibilityNodeInfo find(String prefix) {
        for(AccessibilityNodeInfo n:nodes())if(n.getText()!=null && n.getText().toString().startsWith(prefix))return n;
        return null;
    }
    private AccessibilityNodeInfo await(String prefix) {
        long end=SystemClock.uptimeMillis()+8000;
        while(SystemClock.uptimeMillis()<end){AccessibilityNodeInfo n=find(prefix);if(n!=null)return n;SystemClock.sleep(70);}
        StringBuilder actual=new StringBuilder();for(AccessibilityNodeInfo n:nodes())actual.append(n.getText()).append(" | ");
        throw new AssertionError("Missing "+prefix+"; "+actual);
    }
    private void reveal(String prefix) {
        for(int attempt=0;attempt<18;attempt++) {
            if(find(prefix)!=null)return;
            for(AccessibilityNodeInfo n:nodes())if(n.isScrollable()){
                n.performAction(attempt<9?AccessibilityNodeInfo.ACTION_SCROLL_FORWARD:AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);break;
            }
            SystemClock.sleep(220);
        }
    }
    private void tap(String prefix) {
        reveal(prefix);AccessibilityNodeInfo n=await(prefix);
        while(!n.isClickable() && n.getParent()!=null)n=n.getParent();
        assertTrue("Cannot tap "+prefix,n.performAction(AccessibilityNodeInfo.ACTION_CLICK));
    }
    private String text(InputStream stream) throws IOException {
        BufferedReader reader=new BufferedReader(new InputStreamReader(stream,StandardCharsets.UTF_8));
        StringBuilder out=new StringBuilder();String line;while((line=reader.readLine())!=null)out.append(line).append('\n');
        return out.toString();
    }
    @Test public void productUiChecksAndExportsHealthInMinifiedBuild() throws Exception {
        assertEquals("kapi.ledger.a11yverify",context.getPackageName());
        assertEquals(0,context.getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE);
        String history=context.getSharedPreferences("auto_service_health",0).getString("timeline",null);
        assertNotNull(history);assertTrue(new JSONObject(history).getJSONArray("marks").length()>0);
        ActivityScenario<Activity> scenario=ActivityScenario.launch(context.getPackageManager().getLaunchIntentForPackage(context.getPackageName()));
        try {
            await("记一笔");tap("设置");tap("自动记账");tap("运行检查");tap("开始检查");
            reveal("检查时间：");await("检查时间：");await("后台运行：");
            ui().performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK);
            tap("诊断与反馈");
            File folder=new File(context.getCacheDir(),"diagnostics-share");
            Set<String> before=new HashSet<>();File[] existing=folder.listFiles();if(existing!=null)for(File f:existing)before.add(f.getName());
            tap("分享诊断日志");
            File exported=null;long end=SystemClock.uptimeMillis()+10000;
            while(SystemClock.uptimeMillis()<end) {
                File[] now=folder.listFiles();if(now!=null)for(File f:now)if(!before.contains(f.getName())&&f.getName().endsWith(".zip"))exported=f;
                if(exported!=null){try(ZipFile z=new ZipFile(exported)){if(z.getEntry("service-health.json")!=null)break;}catch(IOException ignored){}}
                SystemClock.sleep(80);
            }
            assertNotNull("Product did not export health",exported);
            try(ZipFile z=new ZipFile(exported)) {
                JSONObject report=new JSONObject(text(z.getInputStream(z.getEntry("service-health.json"))));
                assertTrue(report.has("recent_main_process_exits"));
                int count=report.getJSONArray("lifecycle").length();assertTrue(count>=1 && count<=32);
                assertTrue(report.getJSONArray("recent_main_process_exits").length()<=8);
                try(FileOutputStream out=new FileOutputStream(new File(context.getFilesDir(),"service-health-minified-verified.json"))){out.write(report.toString(2).getBytes(StandardCharsets.UTF_8));}
            }
            // Stop at the chooser, without choosing a person or sending a message.
            ui().performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK);
            exported.delete();
        } finally {scenario.close();}
    }
}
