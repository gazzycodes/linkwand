import android.content.AttributionSource;
import android.os.*;

import java.lang.reflect.Method;

/**
 * Test only: knocks at the door for the keyboard the way the keyboard would, in the name of the one
 * that is installed. Needs root, so it works on test phones only.
 */
public class Keyboard {
    public static void main(String[] a) throws Exception {
        String door = "com.urujlabs.linkwand.bridge";
        Object am =
                Class.forName("android.app.ActivityManager").getMethod("getService").invoke(null);
        Object held =
                am.getClass()
                        .getMethod(
                                "getContentProviderExternal",
                                String.class,
                                int.class,
                                IBinder.class,
                                String.class)
                        .invoke(am, door, 0, new Binder(), "*cmd*");
        Object p = held.getClass().getField("provider").get(held);
        AttributionSource who =
                new AttributionSource.Builder(Integer.parseInt(a[0])).setPackageName(a[1]).build();
        Bundle b = new Bundle();
        if (a.length > 3) b.putString("text", a[3]);
        for (Method m : Class.forName("android.content.IContentProvider").getMethods())
            if (m.getName().equals("call") && m.getParameterCount() == 5) {
                Bundle r = (Bundle) m.invoke(p, who, door, a[2], null, b);
                StringBuilder s = new StringBuilder();
                for (String k : r.keySet())
                    s.append(s.length() > 0 ? " " : "").append(k).append("=").append(r.get(k));
                System.out.println(s);
                System.exit(0);
            }
    }
}
