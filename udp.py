import socket,sys,time
s=socket.socket(socket.AF_INET,socket.SOCK_DGRAM); s.setsockopt(socket.SOL_SOCKET,socket.SO_REUSEADDR,1); s.setsockopt(socket.SOL_SOCKET,socket.SO_REUSEPORT,1); s.bind(("",5149)); s.settimeout(1)
end=time.time()+90
while time.time()<end:
    try: d,a=s.recvfrom(9999)
    except socket.timeout: continue
    print(a[0],d.decode(errors="replace").strip(),flush=True)
