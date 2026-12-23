"""Refresh the shared mark in feature.svg, then export the review assets."""
from pathlib import Path
import re
import subprocess
import xml.etree.ElementTree as ET

from PIL import Image

root = Path(__file__).resolve().parent
icon = (root / 'icon.svg').read_text()
mark = re.search(r'<g id="sprout">.*?</g>', icon, re.S)[0]
feature = root / 'feature.svg'
feature.write_text(re.sub(r'<!-- mark -->|<g id="sprout">.*?</g>', mark,
                          feature.read_text(), count=1, flags=re.S))

# 512 units centered in a 768-unit adaptive viewport (72 of 108 dp).
android = 'http://schemas.android.com/apk/res/android'
ET.register_namespace('android', android)


def attrs(**values):
    return {f'{{{android}}}{key}': value for key, value in values.items()}


vector = ET.Element('vector', attrs(width='108dp', height='108dp',
                                    viewportWidth='768', viewportHeight='768'))
group = ET.SubElement(vector, 'group', attrs(translateX='128', translateY='128'))
for path in ET.fromstring(mark):
    data = attrs(pathData=path.get('d'))
    if path.get('fill') != 'none':
        data.update(attrs(fillColor=path.get('fill')))
    if 'stroke' in path.attrib:
        data.update(attrs(strokeColor=path.get('stroke'), strokeWidth=path.get('stroke-width'),
                          strokeLineCap=path.get('stroke-linecap'), strokeLineJoin=path.get('stroke-linejoin')))
    ET.SubElement(group, 'path', data)
ET.indent(vector)
ET.ElementTree(vector).write(root / 'ic_launcher_foreground.xml', encoding='utf-8', xml_declaration=True)

for name, mode in [('icon', 'RGBA'), ('feature', 'RGB')]:
    png = root / f'{name}.png'
    subprocess.run(['inkscape', root / f'{name}.svg', f'--export-filename={png}',
                    '--export-area-page'], check=True)
    with Image.open(png) as rendered:
        image = rendered.convert('RGBA')
    assert image.getextrema()[3] == (255, 255)
    image.convert(mode).save(png, optimize=True)
