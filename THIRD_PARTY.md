# Work by others

Files in this repository that keep their own license:

| What | Where | From | License |
|---|---|---|---|
| YuNet, finds faces | `android/app/src/main/assets/faces/find.onnx` | [OpenCV Zoo](https://github.com/opencv/opencv_zoo/tree/main/models/face_detection_yunet) | [MIT](licenses/YuNet-MIT.txt) |
| SFace, tells faces apart | `faces/know.onnx` | [OpenCV Zoo](https://github.com/opencv/opencv_zoo/tree/main/models/face_recognition_sface) | [Apache 2.0](licenses/Apache-2.0.txt) |
| YOLOX nano and tiny, find pets | `faces/maybe.onnx`, `faces/pets.onnx` | [Megvii YOLOX](https://github.com/Megvii-BaseDetection/YOLOX) | [Apache 2.0](licenses/Apache-2.0.txt) |
| pet-recognition-small, tells pets apart. Changed: made smaller with onnxruntime `quantize_dynamic` | `faces/which.onnx` | [open-noodle](https://huggingface.co/open-noodle/pet-recognition-small), built on DINOv2 by Meta | [Apache 2.0](licenses/Apache-2.0.txt) |
| Leaflet 1.9.4 | `android/app/src/main/assets/map/` | [Leaflet](https://leafletjs.com) | [BSD 2-Clause](licenses/Leaflet-BSD-2-Clause.txt) |
| Space Grotesk | `android/`, `ios/`, `server/public/grotesk.ttf` | [Florian Karsten](https://github.com/floriankarsten/space-grotesk) | [OFL 1.1](licenses/SpaceGrotesk-OFL.txt) |
| Anek Devanagari | `android/`, `ios/` | [Ek Type](https://github.com/EkType/Anek) | [OFL 1.1](licenses/Anek-OFL.txt) |

Map pictures on Android are © [OpenStreetMap](https://www.openstreetmap.org/copyright) contributors and come from their volunteer-run server. Its [usage policy](https://operations.osmfoundation.org/policies/tiles/) allows it to block heavy use; choose another provider for a large audience.

The photos inside `docs/screenshots/` are from [Unsplash](https://unsplash.com/license) through [Lorem Picsum](https://picsum.photos), among them work by André Spieker, Matthew Wiebe, Schicka, Arvee Marie, Olenka Kotyk, Austin Ban, Kenneth Thewissen, Glen Carrie, Webvilla, Yamon Figurs, Matteo Minelli, Paul Jarvis and Rula Sibai. They are not covered by this project's license.

Libraries that the builds download (AndroidX, Media3, Firebase, OkHttp, Coil, ONNX Runtime, Wrangler, TypeScript) have their own licenses too.
