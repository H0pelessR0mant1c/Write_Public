# On-device OCR models

Write reads text in pictures entirely on the device. These files are bundled into the app.

| File | Model | Source | Licence |
|---|---|---|---|
| `ocr/det.onnx` | PP-OCRv3 mobile text detector | PaddleOCR, ONNX export from `monkt/paddleocr-onnx` (`detection/v3/det.onnx`) | Apache-2.0 |
| `ocr/rec-en.onnx` | PP-OCRv5 English text recogniser | PaddleOCR, ONNX export from `monkt/paddleocr-onnx` (`languages/english/rec.onnx`) | Apache-2.0 |
| `ocr/dict-en.txt` | Character list for the recogniser | same | Apache-2.0 |

The app refuses to load a model whose SHA-256 differs from the value pinned in
`ui/src/main/kotlin/app/write/ui/OcrEngine.kt`:

```
ee40e80071ba3a320d4efda75f3e22047a7d049e9bf7bcaaf9daea23fc21b935  ocr/det.onnx
4e16deb22c4da6468bdca539b2cd3c8687825538b67109177c47d359ab994cd7  ocr/rec-en.onnx
e025a66d31f327ba0c232e03f407ae8d105e1e709e7ccb3f408aa778c24e70d6  ocr/dict-en.txt
```

They are run with ONNX Runtime (MIT). No network access is involved at any point.
