import os,sys,json,subprocess,shutil,time,hashlib,secrets,tempfile
from pathlib import Path
root=Path.cwd()
base=Path(__file__).resolve().parent
jdk_home = Path(os.environ.get('JAVA_HOME') or Path(base.anchor) / 'BuildCache/JEG-local/jdk-25')
java = Path(os.environ.get('JEG_BENCH_JDK') or jdk_home / 'bin')
pack=root/'build/run/packClient'
def setup(arm, snapshot, mixed, port):
    work=Path(tempfile.gettempdir())/'jeg-part-cost-01a28107'
    work.mkdir(exist_ok=True)
    out=work/(('mixed-' if mixed else 'air-')+arm+'-'+str(time.time_ns()))
    out.mkdir()
    print('run',out,flush=True)
    cp=[Path(x) for x in Path('build/run/packClient2/argfile.txt').read_text().splitlines()[1].split(';') if x.endswith('.jar')]
    mod=out/'snapshot'
    if snapshot:
        shutil.copytree(snapshot,mod)
    else:
        for path in ('classes/java/main','classes/java/client','resources/main'):
            shutil.copytree(Path(os.environ.get('JEG_BENCH_BUILD','build'))/path,mod,dirs_exist_ok=True)
    if arm=='disabled':
        for k in ['a10','ah6']+(['yx100','pickup','speedboat','sentry'] if mixed else []):
            p=mod/f'data/jeg/vehicles/{k}.json'
            o=json.loads(p.read_bytes())
            o.pop('breakable_parts')
            for box in o['obb']:box.pop('breakable',None)
            p.write_text(json.dumps(o))
    print('vehicle hash',hashlib.sha256((mod/'ttv/migami/jeg/vehicle/entity/base/VehicleEntity.class').read_bytes()).hexdigest(),flush=True)
    probe=out/'probe'
    probe.mkdir()
    cp=[mod,probe]+cp
    (probe/'fabric.mod.json').write_text(json.dumps({'schemaVersion':1,'id':'raidprobe','version':'1.0.0','entrypoints':{'main':['bench.Probe']}}))
    (out/'mods').mkdir()
    shutil.copy2(Path(os.environ['APPDATA'])/'PrismLauncher/instances/YFTM-creative-perf-20261211/.minecraft/mods/spark-1.10.187-fabric.jar',out/'mods')
    (out/'cp').write_text('-classpath\n'+';'.join(str(p) for p in cp))
    subprocess.run([java/'javac.exe','-proc:none','@cp','-d',probe,base/'Probe.java'],cwd=out,check=True)
    shutil.copytree(pack/'saves/PartDamagePlay',out/'saves/RaidCost',ignore=shutil.ignore_patterns('session.lock','voxy','players'))
    shutil.copytree(root/'src/gametest/resources/pack-config/server/config',out/'config')
    cfg=json.loads((pack/'config/mcpfabric.config.json').read_bytes())
    cfg.update(port=port,writeDiscoveryFile=False,token=secrets.token_hex(32),readToken=secrets.token_hex(32))
    (out/'config/mcpfabric.config.json').write_text(json.dumps(cfg))
    (out/'options.txt').write_text('renderDistance:12\nsimulationDistance:10\nmaxFps:30\npauseOnLostFocus:false\nrenderClouds:"false"\n')
    (out/'config/iris.properties').write_text('enableShaders=false\n')
    (out/'config/spark').mkdir(exist_ok=True)
    (out/'config/spark/config.json').write_text('{"backgroundProfiler":false,"disableResponseBroadcast":true}')
    props=[s.strip() for s in Path('.gradle/loom-cache/launch.cfg').read_text().splitlines() if s.startswith('\t') and '=' in s and 'classPathGroups' not in s]
    return out,[java/'java.exe','-Xmx5G',
        '-Dbench.mixed='+str(mixed).lower(),
        '-Xlog:gc*,safepoint:file=pauses.log:timemillis,uptime,level,tags',
        '-XX:StartFlightRecording=name=cost,settings=profile,maxage=100s','-XX:ActiveProcessorCount=6','-Dorg.lwjgl.system.SharedLibraryExtractPath='+str(out/'natives'),*['-D'+s for s in props],'@cp','net.fabricmc.loader.impl.launch.knot.KnotClient','--gameDir',str(out),'--assetsDir',str(Path.home()/'.gradle/caches/fabric-loom/assets'),'--assetIndex','26.1.2-30','--username','RaidProbe','--accessToken','0','--version','26.1.2','--quickPlaySingleplayer','RaidCost']

def run(arm, snapshot, mixed, port):
 out,command=setup(arm,snapshot,mixed,port)
 env=dict(os.environ,MCP_RUN=str(out))
 logfile=out/'client.log'
 with logfile.open('w') as f:
  proc=subprocess.Popen(command,cwd=out,env=env,stdout=f,stderr=subprocess.STDOUT)
 def rpc(method,params={}):
  raw=subprocess.check_output([sys.executable,'-I','design/playtest/mcp.py',method,json.dumps(params)],env=env,text=True,timeout=12,stderr=subprocess.DEVNULL)
  return raw
 def chat(c):
  info=rpc('session.info')
  session=json.loads(info).get('result',{})
  if session.get('player')!='RaidProbe' or session.get('worldId')!='sp:RaidCost': raise RuntimeError(info[:380])
  if not json.loads(rpc('chat.send',{'message':'/'+c})).get('result',{}).get('sent'):raise RuntimeError(c)
  time.sleep(.3)
 def wait(cond,secs):
  for i in range(secs*2):
   if (out/'error').exists():raise RuntimeError((out/'error').read_text())
   if proc.poll()!=None:raise RuntimeError('exited '+str(proc.returncode))
   if cond():return
   time.sleep(.5)
  raise TimeoutError()
 try:
  wait(lambda:'RaidProbe joined the game' in logfile.read_text(errors='replace'),180)
  time.sleep(4)
  print(rpc('session.info')[:450])
  for c in ['gamemode spectator','gamerule spawn_mobs false','weather clear','time set noon','tp @s 0 199 0 0 -75','forceload add -70 -45 70 45']:chat(c)
  time.sleep(4)
  (out/'begin').touch()
  wait(lambda:(out/'ready').exists(),40)
  chat('spark profiler start --interval 2')
  wait(lambda:(out/'done').exists(),90)
  chat('spark profiler stop --save-to-file')
  wait(lambda:'Profiler stopped & save complete' in logfile.read_text(errors='replace'),45)
  subprocess.run([java/'jcmd.exe',str(proc.pid),'JFR.dump','name=cost','filename=cost.jfr'],cwd=out,timeout=30,check=True)
  if not list(out.rglob('*.sparkprofile')):raise RuntimeError('missing spark profile')
  print((out/'done').read_text())
 finally:
  if proc.poll() is None:proc.terminate()
  proc.wait(timeout=15)
  if not (out/'done').exists():print(logfile.read_text(errors='replace')[-1200:])
 return out
