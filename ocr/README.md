# On-device OCR models

Write reads text in pictures entirely on the device. These files are bundled into the app.

| File | Model | Source | Licence |
|---|---|---|---|
| `ocr/det-v6.onnx` | PP-OCRv6 small text detector | PaddleOCR's official ONNX export, `PaddlePaddle/PP-OCRv6_small_det_onnx` (`inference.onnx`, revision 28fe589) | Apache-2.0 |
| `ocr/rec-v6.onnx` | PP-OCRv6 small text recogniser (50 languages) | `PaddlePaddle/PP-OCRv6_small_rec_onnx` (`inference.onnx`, revision b8f84f0) | Apache-2.0 |
| `ocr/dict-v6.txt` | Character list for the recogniser, one per line | the `character_dict` in that repository's `inference.yml` | Apache-2.0 |

The app refuses to load a model whose SHA-256 differs from the value pinned in
`ui/src/main/kotlin/app/write/ui/OcrEngine.kt`:

```
d73e0058b7a8086bbd57f3d10b8bcd4ff95363f67e06e2762b5e814fe9c9410e  ocr/det-v6.onnx
5435fd747c9e0efe15a96d0b378d5bd157e9492ed8fd80edf08f30d02fa24634  ocr/rec-v6.onnx
b5f2bfe2bdd9448429e3e82b51c789775d9b42f2403d082b00662eb77e401c5d  ocr/dict-v6.txt
```

The two model files match the SHA-256 sums Hugging Face lists for those revisions. Until 1.6.6 Write used PP-OCRv3's
detector and PP-OCRv5's English reader; PP-OCRv6 replaced them after reading more of the words in the owner's private
test photos (all 64: 71.7% to 78.6%; handwriting 30% to 50%), at the same speed.

They are run with ONNX Runtime (MIT). No network access is involved at any point.
