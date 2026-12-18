import sys
# live speed rpm cool volt10 gas flow10 doors locked brake reverse left10 dtc mil arrows lights
v=sys.argv[2:]
body="T,"+",".join(v)
x=0
for ch in body: x^=ord(ch)
open(sys.argv[1],'w').write("$%s*%02X"%(body,x))
