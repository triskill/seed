# Seed — proposed Play artwork

Owner review required before publishing or adopting the launcher. Approve the mark, copy, rights and any required asset declarations. Preview Play crops and launcher masks. “Local” describes the app, not offline AI; keep the listing’s provider and connectivity disclosures.

- `icon.png`: 512 × 512 RGBA, square full bleed. The seed takes the place of the slash in a closing tag.
- `feature.png`: 1024 × 500 opaque RGB. Original vector artwork and system Lato Black/Bold (SIL OFL); no font files bundled.
- `ic_launcher_foreground.xml`: review-only adaptive foreground. Pair with a separate solid `#083D31` background for the proposed look, not the current `seed_green`. No app resources changed.

Edit the paths in `icon.svg` (`sprout` group) and the layout/text in `feature.svg`. Run `python3 render.py` here with Pillow, Inkscape and Lato installed. This replaces the shared `sprout` group in `feature.svg`, generates the XML from simple filled/stroked paths and exports both PNGs. Recheck typography, masks and PNGs after editing.
