import android.content.ClipData;

import java.lang.reflect.Method;

/**
 * Test only: copies words the way any other program on the phone does, or says what lies in the
 * clipboard. Runs as adb's own user.
 */
public class Copy {
    static Object call(String name, ClipData d) throws Exception {
        Object b =
                Class.forName("android.os.ServiceManager")
                        .getMethod("getService", String.class)
                        .invoke(null, "clipboard");
        Object s =
                Class.forName("android.content.IClipboard$Stub")
                        .getMethod("asInterface", android.os.IBinder.class)
                        .invoke(null, b);
        for (Method m : s.getClass().getMethods())
            if (m.getName().equals(name)) {
                Class<?>[] t = m.getParameterTypes();
                Object[] a = new Object[t.length];
                boolean named = false;
                for (int i = 0; i < t.length; i++) {
                    if (t[i] == ClipData.class) a[i] = d;
                    else if (t[i] == String.class) {
                        a[i] = named ? null : "com.android.shell";
                        named = true;
                    } else if (t[i] == int.class) a[i] = 0;
                    else if (t[i] == boolean.class) a[i] = false;
                }
                return m.invoke(s, a);
            }
        throw new Exception("no " + name);
    }

    public static void main(String[] a) throws Exception {
        if (a.length > 0) {
            call("setPrimaryClip", ClipData.newPlainText("words", String.join(" ", a)));
            System.out.println("copied");
        } else {
            ClipData d = (ClipData) call("getPrimaryClip", null);
            System.out.println(
                    d == null
                            ? "empty"
                            : "has="
                                    + d.getItemAt(0).getText()
                                    + " from="
                                    + d.getDescription().getLabel());
        }
        System.exit(0);
    }
}
