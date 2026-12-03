# Shutterweave

Shutterweave is a planned Android camera for night HDR and long exposures. It will combine high-resolution stills (binned or full size, as the handset measures best for night) or a continuous stream of camera frames to capture shadow detail, protect highlights, and render effects such as light trails and silky water.

The first test device is a Huawei phone running HarmonyOS 4. Its exact model, firmware, and usable third-party camera modes will be measured on the phone. The app will use Android Camera2 with no dependency on Google or Huawei mobile services.

- [Implementation plan](docs/implementation-plan.md) covers scope, architecture, milestones, and release criteria.
- [Huawei probe and device validation](docs/device-validation.md) specifies what to build and measure first.
- [Capture, image processing, and export](docs/imaging-pipeline.md) specifies the capture recipes, merge, rendering, and output tests.

This repository currently contains planning documents. See [LICENSE](LICENSE).
