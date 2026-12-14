"""Read an instrumentation artifact from the debuggable emulator app."""
import os,subprocess,sys
from pathlib import Path
adb=Path(os.environ['LOCALAPPDATA'])/'Android/Sdk/platform-tools/adb.exe'
result=subprocess.run([str(adb),'-s','emulator-5564','exec-out','run-as','com.interfaz.roadview','cat','files/'+sys.argv[1]],capture_output=True,check=True)
Path(sys.argv[2]).write_bytes(result.stdout)
