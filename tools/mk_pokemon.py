import json,csv,sys
d=json.load(open('/home/claude/data/gm.json'))
ja={}
for r in csv.DictReader(open('/home/claude/data/names.csv',encoding='utf-8')):
    if r['local_language_id']=='1': ja[int(r['pokemon_species_id'])]=r['name']
FORM={'alolan':'アローラ','galarian':'ガラル','hisuian':'ヒスイ','paldean':'パルデア','female':'♀','male':'♂',
'incarnate':'けしん','therian':'れいじゅう','origin':'オリジン','altered':'アナザー','sky':'スカイ','land':'ランド',
'attack':'アタック','defense':'ディフェンス','speed':'スピード','normal':'ノーマル','plant':'くさき','sandy':'すなち','trash':'ゴミ',
'sunny':'たいよう','rainy':'あまみず','snowy':'ゆきぐも','overcast':'ネガ','average':'ふつう','small':'ちいさい','large':'おおきい','super':'とくだい',
'heat':'ヒート','wash':'ウォッシュ','frost':'フロスト','fan':'スピン','mow':'カット','hero':'マイティ','zero':'ナイーブ',
'baile':'めらめら','pom_pom':'ぱちぱち','pau':'ふらふら','sensu':'まいまい','midday':'まひる','midnight':'まよなか','dusk':'たそがれ',
'combat':'コンバット','blaze':'ブレイズ','aqua':'ウォーター','armored':'アーマード','aria':'ボイス','pirouette':'ステップ',
'ordinary':'いつも','resolute':'かくご','standard':'ノーマル','zen':'ダルマ','galarian_standard':'ガラル','shield':'シールド','blade':'ブレード',
'complete':'パーフェクト','10':'10%','50':'50%','crowned_sword':'けんのおう','crowned_shield':'たてのおう','hangry':'はらぺこ','full_belly':'まんぷく',
'single_strike':'いちげき','rapid_strike':'れんげき','ice_rider':'はくばじょう','shadow_rider':'こくばじょう','dawn_wings':'あかつきのつばさ','dusk_mane':'たそがれのたてがみ',
'east_sea':'ひがしのうみ','west_sea':'にしのうみ','burn':'ブレイズ','chill':'フリーズ','douse':'アクア','shock':'イナズマ',
'red_striped':'あかすじ','blue_striped':'あおすじ','white_striped':'しろすじ','solo':'たんどく','school':'むれた','disguised':'ばけたすがた',
'small':'ちいさい','jr':'','mime':'','oh':'','o':'','z':'','5th_anniversary':'5しゅうねん','pop_star':'ポップスター','rock_star':'ロックスター',
'libre':'マスクド','kariyushi':'かりゆし','horizons':'ホライゾン','shaymin':'','spring':'はる','summer':'なつ','autumn':'あき','winter':'ふゆ',
'family_of_four':'4にんかぞく','family_of_three':'3にんかぞく','two':'','three':'','hearthflame':'かまど','wellspring':'いど','cornerstone':'いしずえ','teal':'みどり',
'curly':'そったすがた','droopy':'たれたすがた','stretchy':'のびたすがた','green':'ミドリ','blue':'ブルー','yellow':'イエロー','red':'レッド','white':'ホワイト','black':'ブラック',
'chest':'ハコ','roaming':'とほ','sunshine':'ポジ','eternal':'えいえん','power_construct':'','f':'','m':'','unbound':'ときはなたれし','core':'コア'}
TYPES='normal fire water grass electric ice fighting poison ground flying psychic bug rock ghost dragon dark steel fairy'.split()
TJA='ノーマル ほのお みず くさ でんき こおり かくとう どく じめん ひこう エスパー むし いわ ゴースト ドラゴン あく はがね フェアリー'.split()
for t,j in zip(TYPES,TJA): FORM.setdefault(t,j)
keep=[p for p in d if p.get('released') and 'shadow' not in p['speciesId'].split('_') and '_mega' not in p['speciesId'] and 'primal' not in p['speciesId']
      and not p['speciesId'].endswith('_xl') and 'duplicate' not in (p.get('tags') or [])]
ids={p['speciesId']:i for i,p in enumerate(keep)}
base_ids={}
out=[];unk=set()
for p in keep:
    sid=p['speciesId']; dex=p['dex']
    name=ja.get(dex,p['speciesName'])
    # form suffix
    root=None
    for q in keep:
        pass
    parts=sid.split('_')
    # find longest prefix that matches the "plain" species id for this dex
    label=''
    if '(' in p['speciesName']:
        # take suffix from id after base species word(s)
        en=p['speciesName'].split('(')[0].strip().lower().replace(' ','_').replace('.','').replace("'",'').replace('-','_').replace('é','e').replace(':','')
        suf=sid[len(en)+1:] if sid.startswith(en+'_') else '_'.join(parts[1:])
        if suf in FORM: label=FORM[suf]
        else:
            segs=[FORM.get(s) for s in suf.split('_')]
            if all(s is not None for s in segs): label=''.join(segs)
            else:
                label=p['speciesName'].split('(')[1].rstrip(')'); unk.add((sid,suf))
    out.append([sid,name,label,p['baseStats']['atk'],p['baseStats']['def'],p['baseStats']['hp'],p['dex']])
# children
kids=[[] for _ in keep]
for i,p in enumerate(keep):
    f=p.get('family') or {}
    for e in f.get('evolutions') or []:
        if e in ids and ids[e] not in kids[i]: kids[i].append(ids[e])
    par=f.get('parent')
    if par in ids and i not in kids[ids[par]]: kids[ids[par]].append(i)
for i,o in enumerate(out): o.append(kids[i])
# dedupe identical name+label+stats
seen={};final=[]
print('unknown forms:',sorted(unk)[:80],len(unk),file=sys.stderr)
rows=[[o[1],o[2],o[3],o[4],o[5],o[6],o[7]] for o in out]
json.dump(rows,open('/home/claude/build/data.json','w'),ensure_ascii=False,separators=(',',':'))
print(len(rows))
for r in rows:
    if r[0] in ('カチコール','クレベース','ロコン','キュウコン','ミネズミ','ミルホッグ','ニャース','オドリドリ'): print(r)
