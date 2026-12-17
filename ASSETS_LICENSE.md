# Bundled IR Database & Protocol Asset Licensing (`ASSETS_LICENSE.md`)

## 1. Bundled IR Asset Database (`app/src/main/assets/ir_database.json`)

- **License:** `CC0-1.0` (Creative Commons Zero v1.0 Universal — Public Domain Dedication)
- **Provenance:**
  - Public physical infrared protocol specifications (NEC, 16-bit Extended NEC, Samsung32, Sony SIRC 12/15/20-bit, Philips RC5/RC6, Kaseikyo/Matsushita, and RCA/Thomson 56 kHz & 38 kHz).
  - Public-domain / `CC0-1.0` infrared code tables informed by community-contributed `CC0-1.0` datasets such as `Lucaslhm/Flipper-IRDB` (<https://github.com/Lucaslhm/Flipper-IRDB>, licensed `CC0-1.0`).
- **Scope:** Covers 400 IR remote control templates across five appliance categories (`TV`, `AIR_CONDITIONER`, `FAN`, `AUDIO`, `SET_TOP_BOX`) for global and Philippine household brands (including TCL Google TV / Android TV / Roku TV / Thomson RCA, Samsung, LG, Sony, Philips, Hisense, Coocaa, Skyworth, Devant, Astron, Sharp, Panasonic, Xiaomi, Toshiba, Haier, Carrier, Condura, Daikin, Midea, Koppel, Kolin, Gree, Asahi, Standard, Hanabishi, KDK, Dowell, Camel, Konzert, Platinum, JBL, Bose, Cignal, SkyCable, GMA Affordabox, ABS-CBN TVplus, GSat, and ISDB-T / DTV).

## 2. Curated Flipper-IRDB Expansion (`app/src/main/assets/flipper_irdb/`)

- **License:** `CC0-1.0` (Creative Commons Zero v1.0 Universal — Public Domain Dedication)
- **Source:** Curated `.ir` profiles from `Lucaslhm/Flipper-IRDB` (<https://github.com/Lucaslhm/Flipper-IRDB>, `LICENSE`: `CC0-1.0`), indexed by `app/src/main/assets/flipper_irdb/catalog.json` and parsed at runtime by `FlipperIrParser.kt`.
- **Scope:** 78 curated `.ir` templates (~313 KB uncompressed) expanding `AIR_CONDITIONER`, `FAN`, `AUDIO`, and `SET_TOP_BOX` brands and adding four new appliance categories:
  - `PROJECTOR` (Epson, BenQ, Optoma, ViewSonic, Acer, Sony, LG, Dell, NEC, Panasonic)
  - `STREAMING` (Roku, Apple TV, Xiaomi Mi Box, Mecool, Formuler, MAG)
  - `DVD_BLURAY` (Sony, Samsung, LG, Panasonic, Pioneer)
  - `LED_LIGHTING` (Generic 44-Key RGB / RGB Bulb, Govee, Tuya, Monster Basics, Keepsmile)

## 3. Explicit Clean-Room & Exclusion Guarantees

1. **Zero GPL-3.0 Code or Assets:**
   - No source code, binary assets, or IR database files from `iodn/android-ir-blaster` (GPL-3.0-only) or any other GPL-licensed project are included or copied in this repository.
   - All IR protocol encoders (`IrProtocol.kt`), Flipper `.ir` parser (`FlipperIrParser.kt`), and USB IR transmitter/receiver routines (`ElkSmartUsbProtocol.kt`, `UsbIrTransmitter.kt`, `IrLearningReceiver.kt`) are clean-room Kotlin implementations written from public wire-format and physical timing specifications.
2. **Zero `probonopd/irdb` Assets:**
   - No files, templates, or derivatives from `probonopd/irdb` (which carries a custom hardware/notification license) are bundled or redistributed in `app/src/main/assets/ir_database.json`, `app/src/main/assets/flipper_irdb/`, or anywhere in this repository.
