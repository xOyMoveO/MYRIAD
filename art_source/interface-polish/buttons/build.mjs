// Editable vector master. One pixel grid for every density, no type or baked translations.
// Run from any directory with Node.js and librsvg's rsvg-convert.
import {writeFileSync, mkdirSync} from 'node:fs';
import {fileURLToPath} from 'node:url';
import {execFileSync} from 'node:child_process';
import {join} from 'node:path';
const here=fileURLToPath(new URL('.',import.meta.url));
const runtime=join(here,'../../../src/main/resources/assets/myriad/textures/gui/polish');
const names=['primary','secondary','danger','back','tab','icon','compact','row','card','field','toggle','slot','rail','primarySmall'];
const states=['idle','point','chosen','down','disabled'];
// 400 × 96 artboards. Slice at x = 84 and 316. The leading 96 px alone form a medallion.
const shape={
 primarySmall:'M3 24 22 5H378L397 24V72L378 91H22L3 72Z',
 rail:'M3 6H370L396 32V66L373 90H3Z',
 primary:'M3 48 22 20H37L49 6H156L166 3H234L244 6H351L363 20H378L397 48 378 76H363L351 90H244L234 93H166L156 90H49L37 76H22Z',
 secondary:'M3 23 23 4H374L397 27V71L377 92H22L3 73Z',
 danger:'M3 33 29 5H385L397 16V63L371 91H15L3 80Z',
 back:'M3 48 44 6H395L382 48 395 90H44Z',
 tab:'M2 89 15 19 32 5H368L385 19 398 89Z',
 icon:'M3 29 28 4H68L93 29V67L68 92H28L3 67Z',
 compact:'M3 16 15 4H395V80L383 92H3Z',
 row:'M2 12 13 3H384L396 14V82L385 93H2Z',
 card:'M3 16 16 3H375L397 25V82L384 93H25L3 71Z',
 field:'M3 15 14 5H383L397 19V81L387 91H16L3 78Z',
 toggle:'M2 4H383L398 19V78L383 92H2Z',
 slot:'M3 20 20 3H380L397 20V76L380 93H20L3 76Z'
};
const path=(d,fill,alpha=1)=>'<path d="'+d+'" fill="'+fill+'" opacity="'+alpha+'"/>';
const stroke=(d,c,w,alpha=1)=>'<path d="'+d+'" fill="none" stroke="'+c+'" stroke-width="'+w+'" stroke-linejoin="round" opacity="'+alpha+'"/>';
const gradient=(id,colors,x=0,y=1)=>'<linearGradient id="'+id+'" x2="'+x+'" y2="'+y+'">'+colors.map(([at,c,a=1])=>'<stop offset="'+at+'" stop-color="'+c+'" stop-opacity="'+a+'"/>').join('')+'</linearGradient>';
const paint=id=>'url(#'+id+')';
const symmetric=fragment=>fragment+'<g transform="translate(400 0) scale(-1 1)">'+fragment+'</g>';
const metal=paint('metal'), pewter=paint('pewter');
let defs=gradient('metal',[[0,'#a76f39'],[.14,'#ffebb5'],[.26,'#d19954'],[.43,'#fff1c6'],[.68,'#ad764d'],[.9,'#fbe2a4'],[1,'#b4854b']],1,0)
 +gradient('pewter',[[0,'#58869c'],[.34,'#b5dfd8'],[.7,'#54869e'],[1,'#8bbaca']],1,0)
 +gradient('foil',[[0,'#fff0ba'],[.32,'#ddae67'],[.42,'#876140'],[.86,'#f9dba1'],[1,'#916136']])
 +gradient('shell',[[0,'#60fff3'],[.16,'#179da2'],[.56,'#054759'],[1,'#11233f']])
 +gradient('obsidian',[[0,'#486981'],[.24,'#203e58'],[.58,'#10233d'],[1,'#0a192e']])
 +gradient('wash',[[0,'#3b868e',.52],[.56,'#225477',.22],[1,'#1c354e',0]],1,0)
 +gradient('ink',[[0,'#022035',0],[.25,'#051326',.5],[.76,'#051326',.54],[1,'#031833',0]],1,0);
const palettes={
 rail:['#253f50','#152c40','#102338','#0f1b31','#152c42'],
 primarySmall:['#4bd8c5','#0c8789','#075c6e','#0f8290','#30ceb8'],
 primary:['#4bd8c5','#0c8789','#075c6e','#0f8290','#30ceb8'],
 secondary:['#537e91','#23455e','#102c48','#122640','#294967'],
 danger:['#e39374','#7f4143','#4a2537','#3d2134','#853d43'],
 back:['#456078','#1d314c','#0e1a30','#11243b','#28455e'],
 field:['#0b1021','#0a1727','#0d2037','#142d47','#24516a'],
 compact:['#57738a','#213b56','#162b47','#10243b','#324b5e'],
 icon:['#376379','#18364f','#0e263d','#102136','#183c57'],
 card:['#365672','#1b374e','#122840','#0a192b','#15334b'],
 slot:['#38617b','#1f3c54','#13253e','#0d1e36','#19374f']
};
for (const [key,p] of Object.entries({...palettes,selected:['#66e7d7','#1c7b85','#0e4c5b','#0c4049','#298e8a'],disabled:['#3b5268','#1d3041','#19293b','#102031','#1e3448']}))
 defs+=gradient(key,p.map((color,i)=>[[0,.13,.48,.86,1][i],color]));
for(const name of names) defs+='<clipPath id="cut-'+name+'">'+path(shape[name],'#fff')+'</clipPath>';
function panel(name,state) {
 const active=state!=='disabled', hot=state==='point', down=state==='down', selected=state==='chosen';
 const main=name==='primary', row=['row','toggle'].includes(name), tab=name==='tab', icon=name==='icon', danger=name==='danger';
 const edge=!active?'#5e7689':danger?(hot?'#ffe8ac':'#ffb58b'):hot?'#98fff0':main||selected?metal:pewter;
 const glint=!active?'#617684':danger?'#f1a079':selected?'#ffe7a7':'#75ede3';
 const face=shape[name], fill=paint(!active?'disabled':selected&&!danger?'selected':palettes[name]?name:'secondary');
 const plain=(tab||row)&&!selected&&!hot&&!down;
 let art='';
 if (!plain) {
   art+=path(face,fill,row?.76:1);
   if(row) art+=path(face,paint('wash'));
   if (!row&&!tab&&!icon && name!=='rail') {
     // Stacked mineral planes and two sweeps of fine wave inlay, clear in the type area.
     art+=path('M0 0H400V24L322 18 260 39 161 24 0 58Z','#d9fff2',main?.10:.055);
     art+=path('M2 94 99 60 173 76 270 51 391 62 403 101Z','#03081a',.16);
     art+=path('M0 0H58L102 96H76ZM59 0H69L115 96H108ZM380 0H419L343 96H299Z',glint,.045);
     for(let i=0;i<(name==='card'||name==='slot'?0:5);i++) art+=symmetric(stroke('M-10 '+(63+i*7)+'Q24 '+(26+i*5)+' 55 '+(48+i*5)+'T137 '+(74+i*4),glint,1.65,active?.17:.05));
     art+=path(face,paint('ink'),main?.34:.49);
   }
   if(hot)art+=path(face,danger?'#ff8c70':'#57f4de',danger?.075:main?.085:.18);
   if(down)art+=path(face,'#030d20',.56)+stroke(face,glint,17,.22);
 }
 if (!row&&!tab) {
   art+=stroke(face,'#020914',12,.62);
   art+=stroke(face,edge,main?9:name==='rail'?4:6.5,name==='rail'&&!hot?.5:1);
   if(active&&!icon&&name!=='compact')art+=stroke('M55 11H345',glint,1.6,hot?.9:.32);
 }
 if (active) {
   switch(name) {
    case 'primarySmall':
     art+=symmetric(path('M3 25 22 6H53L25 12 9 30 3 51Z M3 68 23 90H52L24 84 9 63Z',paint('foil')));
     break;
    case 'rail':
     art+=path('M4 5H102L72 91H4Z',paint('wash'),.65)
       +path('M4 5H13V91H4Z',hot?glint:paint('foil'))
       +stroke('M352 87H371L392 66',metal,4)
       +stroke('M351 9H370L392 31',pewter,3);
     break;
    case 'primary':
     art+=symmetric(path('M7 48 24 24H38L54 8H71L39 37V59L71 89H55L38 72H24Z',paint('foil'))
        +path('M15 48 32 27 52 48 32 69Z','#12253c')
        +path('M19 48 32 31 46 48 32 65Z',paint('shell'))
        +path('M19 48 32 31V48Z','#c2fff5')
        +path('M32 48 46 48 32 65Z','#33c7bf')
        +stroke('M76 11 57 30M76 85 57 66',paint('foil'),3));
     break;
    case 'secondary':
     art+=symmetric(path('M3 25 25 4H68L45 11H26L10 29V46L3 56Z',paint('foil'))
        +path('M4 63 28 87H49L56 94H22L3 74Z',pewter)
        +path('M11 48 18 39 25 48 18 57Z',glint)
        +stroke('M29 48 40 48',glint,2,.68));
     break;
    case 'danger':
     art+=path('M1 34 30 4H46L3 55ZM354 92 397 41V62L371 92Z',paint('foil'))
       +stroke('M8 64 52 9M347 88 392 32','#ff927a',3);
     break;
    case 'back':
     art+=stroke('M52 16 20 48 52 80',metal,5)+stroke('M14 48H50',glint,3);
     break;
    case 'compact':
     art+=path('M2 17 15 3H39L30 8H17L5 21Z M397 83 383 93H356L367 88H382L397 74Z',metal);
     break;
    case 'field':
     art+=path('M344 6H404V90H330Z',paint('wash'))+stroke('M350 20 340 76',pewter,2,.6);
     break;
    case 'icon':
     art+=path('M2 30 28 4H44L8 38Z M92 67 67 94H52L88 60Z',paint('foil'));
     break;
    case 'slot':case 'card':
     art+=symmetric(stroke('M7 31V23L22 7H52M6 65V74L21 89H39',selected?glint:metal,4));
     break;
   }
 }
 if (tab) {
   art+=path('M0 84H400V89H0Z',selected?metal:edge,selected?1:hot?.86:.4);
   if(selected||hot)art+=symmetric(path('M2 86 25 64 19 80H57L66 87Z',metal));
 }
 if(row) {
   art+=path('M12 88H392V92H12Z',pewter,active?.48:.28);
   if(selected)art+=path('M2 9H15L10 28V67L15 86H2Z',glint);
 }
 if(!active&&!tab&&!row&&!icon)art+=symmetric(stroke('M9 77 29 54M19 77 39 54','#879aa7',3,.54));
 if(down)art+=stroke('M24 10H376','#051122',10,.9);
 return '<g clip-path="url(#cut-'+name+')">'+art+'</g>';
}
let body='';
for(const [y,name] of names.entries())
 for(const [x,state] of states.entries())
  body+='<g id="'+name+'-'+state+'" transform="translate('+x*400+' '+y*96+')">'+panel(name,state)+'</g>\n';
const svg='<svg xmlns="http://www.w3.org/2000/svg" width="2000" height="1344" viewBox="0 0 2000 1344" role="img" aria-labelledby="title desc"><title id="title">MYRIAD · 玉扣与潮纹</title><desc id="desc">'+names.join(', ')+' / '+states.join(', ')+'</desc><defs>'+defs+'</defs>\n'+body+'</svg>\n';
if (/NaN|undefined|Infinity/.test(svg)||names.length*states.length!==70) throw Error('Bad artboard');
const file=join(here,'buttons.svg');
writeFileSync(file,svg);
mkdirSync(runtime,{recursive:true});
execFileSync('rsvg-convert',['-o',join(runtime,'buttons.png'),file]);
execFileSync('rsvg-convert',['-o',join(runtime,'emblems.png'),join(here,'emblems.svg')]);
