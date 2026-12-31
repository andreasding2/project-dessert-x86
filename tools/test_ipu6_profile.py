#!/usr/bin/env python3
"""Does our OV5675 profile fit Intel's camera pack on Alder Lake, although Intel tunes that sensor for Meteor Lake only?

    tools/test_ipu6_profile.py ROOT.TGZ PROFILE.XML

Every graph the sensor's settings use, and every node in them, must be the same in the two platforms' descriptors; and each output the
profile offers, alone and next to the full-size still, must have settings in Intel's graph file. Prints IPU6_PROFILE_TEST_PASS.
"""
import re, sys, tarfile
import xml.etree.ElementTree as ET

tar = tarfile.open(sys.argv[1])
read = lambda n: ET.fromstring(tar.extractfile('./etc/camera/' + n).read())
text = lambda e: re.sub(r'\s+', ' ', ET.tostring(e).decode()).strip()
adl, mtl, sets = read('ipu6ep/gcss/graph_descriptor.xml'), read('ipu6epmtl/gcss/graph_descriptor.xml'), read('ipu6epmtl/gcss/graph_settings_ov5675.xml')
bad = []
used = {(s.get('id'), c.tag) for s in sets.iter('settings') for c in s}
for g in {i for i, _ in used}:
    a, b = ([text(x) for x in r.iter('graph') if x.get('id') == g] for r in (adl, mtl))
    if not a or a != b:
        bad.append('graph %s differs' % g)
nodes = [{n.get('name'): text(n) for n in r.find('nodes')} for r in (adl, mtl)]
for n in {t for _, t in used}:
    if n not in nodes[0] or nodes[0][n] != nodes[1].get(n):
        bad.append('node %s differs' % n)
if not sets.get('version', sets.find('.//graph_settings').get('version') if sets.tag != 'graph_settings' else '').startswith('IPU6_EP'):
    bad.append('settings are not for IPU6 EP')
have = {frozenset((c.get('width') + 'x' + c.get('height'), c.tag) for c in s if re.fullmatch(r'video\d', c.tag)) for s in sets.iter('settings')}
have = {tuple(sorted(w for w, _ in x)) for x in have if x}
offer = re.findall(r'V4L2_PIX_FMT_NV12,(\d+x\d+),0,0', re.search(r'<supportedStreamConfig value="([^"]*)"', open(sys.argv[2]).read()).group(1))
for o in offer:
    if (o,) not in have:
        bad.append('no settings for ' + o)
    if o != '2560x1920' and tuple(sorted((o, '2560x1920'))) not in have:
        bad.append('no settings for %s with the still' % o)
for need in ('1920x1080', '1600x1200', '2560x1920'):
    if need not in offer:
        bad.append('profile lacks ' + need)
print('\n'.join(bad) or 'IPU6_PROFILE_TEST_PASS')
sys.exit(bool(bad))
