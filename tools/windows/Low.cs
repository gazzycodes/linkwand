using System;
using System.Runtime.InteropServices;

/// Starts a program with the rights an ordinary program has, the way it is on everybody's PC.
public class Low {
    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    struct SI {
        public int cb;
        public string a, b, c;
        public int x, y, w, h, cw, ch, fill, flags;
        public short show, r2;
        public IntPtr r3, i, o, e;
    }

    [StructLayout(LayoutKind.Sequential)]
    struct PI {
        public IntPtr p, t;
        public int pid, tid;
    }

    [StructLayout(LayoutKind.Sequential)]
    struct Label {
        public IntPtr sid;
        public uint attr;
    }

    [DllImport("advapi32.dll", SetLastError = true)]
    static extern bool SaferCreateLevel(uint scope, uint level, uint open, out IntPtr h, IntPtr r);
    [DllImport("advapi32.dll", SetLastError = true)]
    static extern bool SaferComputeTokenFromLevel(IntPtr l, IntPtr token, out IntPtr h, uint f, IntPtr r);
    [DllImport("advapi32.dll", SetLastError = true, CharSet = CharSet.Unicode)]
    static extern bool ConvertStringSidToSid(string s, out IntPtr sid);
    [DllImport("advapi32.dll")]
    static extern int GetLengthSid(IntPtr s);
    [DllImport("advapi32.dll", SetLastError = true)]
    static extern bool SetTokenInformation(IntPtr t, int k, ref Label l, int n);
    [DllImport("advapi32.dll", SetLastError = true, CharSet = CharSet.Unicode)]
    static extern bool CreateProcessAsUser(IntPtr t, string app, string cmd, IntPtr pa, IntPtr ta, bool inherit, uint f,
        IntPtr env, string dir, ref SI si, out PI pi);

    static string Failed(string what) { return what + " " + Marshal.GetLastWin32Error(); }

    public static string Start(string cmd, string dir) {
        IntPtr level, token, sid;
        // An ordinary user's rights,
        if (!SaferCreateLevel(2, 0x20000, 1, out level, IntPtr.Zero)) return Failed("level");
        if (!SaferComputeTokenFromLevel(level, IntPtr.Zero, out token, 0, IntPtr.Zero)) return Failed("token");
        // and the medium label that Windows gives to ordinary programs.
        ConvertStringSidToSid("S-1-16-8192", out sid);
        var x = new Label { sid = sid, attr = 0x20 };
        if (!SetTokenInformation(token, 25, ref x, Marshal.SizeOf(x) + GetLengthSid(sid))) return Failed("label");
        var si = new SI();
        si.cb = Marshal.SizeOf(si);
        si.b = "winsta0\\default";
        PI pi;
        bool ok = CreateProcessAsUser(token, null, cmd, IntPtr.Zero, IntPtr.Zero, false, 0x08000000, IntPtr.Zero, dir,
            ref si, out pi);
        return ok ? "started" : Failed("start");
    }
}
