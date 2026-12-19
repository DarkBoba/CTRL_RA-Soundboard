"""Rebuild CTRL_RA using Python 3, JDK 17+ and official Android SDK command line tools."""
import os, shutil, subprocess, sys, tempfile, zipfile
from pathlib import Path
base=Path(__file__).resolve().parent
src=base/'app'/'src'/'main'
sdk=os.environ.get('ANDROID_SDK_ROOT') or os.environ.get('ANDROID_HOME')
if not sdk: sys.exit('Set ANDROID_SDK_ROOT or ANDROID_HOME first.')
sdk=Path(sdk)
tools=sdk/'build-tools'/'35.0.0'
if os.environ.get('CTRL_RA_BUILD_TOOLS'): tools=Path(os.environ['CTRL_RA_BUILD_TOOLS'])
android=sdk/'platforms'/'android-35'/'android.jar'
def run(*args):
    subprocess.run([str(x) for x in args],check=True)
def exe(name):
    return tools/(name+('.exe' if os.name=='nt' else ''))
if not android.exists() or not exe('aapt2').exists():
    sys.exit('Install Android SDK Platform 35 and Android SDK Build-Tools 35.0.0.')
key=Path(os.environ.get('CTRL_RA_KEYSTORE',base/'signing.p12'))
alias=os.environ.get('CTRL_RA_ALIAS','ctrlra')
if not key.exists():
    print('Creating a local signing key. Keep it private for future upgrades.')
    run('keytool','-genkeypair','-alias',alias,'-keyalg','RSA','-keysize','3072','-validity','12000','-keystore',key,'-storetype','PKCS12','-dname','CN=CTRL_RA Local Build')
out=base/'CTRL_RA-custom.apk'
with tempfile.TemporaryDirectory() as tmp:
    path=Path(tmp)
    cl=path/'classes';cl.mkdir()
    dex=path/'dex';dex.mkdir()
    res=path/'compiled.zip';apk=path/'app.apk';ready=path/'aligned.apk'
    run(exe('aapt2'),'compile','--dir',src/'res','-o',res)
    run(exe('aapt2'),'link','-I',android,'--manifest',src/'AndroidManifest.xml','-A',src/'assets','-o',apk,res)
    run('java','-m','jdk.compiler/com.sun.tools.javac.Main','-source','8','-target','8','-Xlint:-options','-encoding','UTF-8',
        '-bootclasspath',str(android)+os.pathsep+str(tools/'core-lambda-stubs.jar'),'-d',cl,*sorted((src/'java').rglob('*.java')))
    run('java','-cp',tools/'lib'/'d8.jar','com.android.tools.r8.D8','--min-api','29','--lib',android,'--output',dex,*sorted(cl.rglob('*.class')))
    with zipfile.ZipFile(apk,'a') as z:z.write(dex/'classes.dex','classes.dex',compress_type=zipfile.ZIP_DEFLATED)
    run(exe('zipalign'),'-f','-p','4',apk,ready)
    sign=('java','-jar',tools/'lib'/'apksigner.jar')
    run(*sign,'sign','--ks',key,'--ks-key-alias',alias,'--v4-signing-enabled','false','--out',out,ready)
    run(*sign,'verify','--verbose','--print-certs',out)
    run(exe('zipalign'),'-c','-p','4',out)
print(out)
