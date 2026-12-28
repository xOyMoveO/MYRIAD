# MYRIAD Menu UI 2:1 Ornate Sprite Suite

Generates 27 crisp 2:1 pixel-art UI sprites + `.png.mcmeta` (`"blur": false`) under
`src/main/resources/assets/myriad/textures/gui/sprites/{lobby,draft,match}/`:

- **Sculpted 96×96 Panels** (`lobby/panel`, `draft/panel`, nine-slice `48×48`, border `14`): stepped antique-bronze/gilded cloud-fret corner clasps, 4 faceted diamond jade/gold cabochons, dual bronze rivets, recessed double-rail filigree, and subtle carved diagonal Xuan-stone grain.
- **Dedicated Non-Stretched Ornaments**: `match/panel_crest` (`128×20` top filigree crown), `match/panel_finial` (`96×12` bottom finial), `match/divider_ornament` (`128×12` diamond-center divider).
- **Winged 96×44 Buttons** (`match/button*`, nine-slice `48×22`, per-side border `8/8/5/5`): sculpted end-caps with faceted diamond rivets + gilded emerald-enamel primary CTA states.
- **Recessed Subpanels** (`match/subpanel`, `match/subpanel_hover`, `64×64`, border `6`): carved ink-stone cards with antique bronze corner L-tacks and micro jade gems.
- **Animated Faceted-Gem Toggles** (`match/toggle_*` + separated `toggle_track_*` & `toggle_knob_*`, `52×26` / `24×24`) for smooth real-time knob sliding.
- **Engraved Sliders & Faction Frames** (`match/slider_track`, `slider_thumb*`, `draft/card`, `match/guardian_frame`, `match/destruction_frame`).

Run from repo root:
```bash
python art_source/menu_ui/generate_menu_sprites.py
python art_source/menu_ui/generate_info_sprites.py
```

## Player Info & Hero Cultivation Suite (`generate_info_sprites.py`)

Generates 18 additional 2:1 pixel-art sprites + `.png.mcmeta` (`"blur": false`) for `FirstGroupScreen` (`角色修行`) and the former `InfoScreen` (retired):

- **512×256 Cloud-Fret Cultivation Frame** (`skill_choice/panel/myriad_default`, nine-slice `256×128`, border `20/20/17/17`): transparent chamfered cut corners, antique-bronze cloud-fret corner clasps with faceted emerald cabochons, inlaid jade-gold dual rail, opaque carved Xuan-stone center (passes `SkillChoiceUiChecks`).
- **32×32 Navigation Emblems** (`cultivation/navigation/{skills,attributes,supplies}`): Jade Spirit-Sword star, Five-Meridian ascending pillars, and Celadon Elixir Gourd (auto-discovered by `CultivationIcons.navigation`).
- **Ornate Nine-Slice Cards, Tabs, Icon Sockets, Popover & Scrollbar** (`cultivation/card_{idle,hover,learned,selected,locked}`, `cultivation/tab_{idle,hover,selected}`, `cultivation/icon_frame_{idle,gold,locked}`, `cultivation/tooltip_panel`, `cultivation/scrollbar_{track,thumb}`).
