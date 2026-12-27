import fs from 'node:fs';
import {NtExecutable,NtExecutableResource} from 'pe-library';
import {Resource,Data} from 'resedit';
const [source,ico,dest]=process.argv.slice(2);
const exe=NtExecutable.from(fs.readFileSync(source));
const res=NtExecutableResource.from(exe);
const group=Resource.IconGroupEntry.fromEntries(res.entries)[0];
if(!group)throw Error('Missing icon group');
const icon=Data.IconFile.from(fs.readFileSync(ico));
Resource.IconGroupEntry.replaceIconsForResource(res.entries,group.id,group.lang,icon.icons.map(item=>item.data));
const [version]=Resource.VersionInfo.fromEntries(res.entries);
version.setFileVersion(0,20,1,1,1033);
version.setProductVersion(0,20,1,1,1033);
version.setStringValues({lang:1033,codepage:1200},{
  FileDescription:'CTRL_RA Soundboard',ProductName:'CTRL_RA Soundboard',
  CompanyName:'CTRL_RA',OriginalFilename:'CTRL_RA Soundboard.exe',InternalName:'CTRL_RA Soundboard',
  ProductVersion:'0.20.1-rc.1'
});
version.outputToResourceEntries(res.entries);
res.outputResource(exe);
fs.writeFileSync(dest,Buffer.from(exe.generate()),{flag:'wx'});
