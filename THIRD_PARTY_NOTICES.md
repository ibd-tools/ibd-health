# Third-party sources and licenses

This file is also shown in the app (Settings, "Licenses"). The license texts named below are in `LICENSES/`
(AGPL-3.0: `LICENSE` and `LICENSES/AGPL-3.0.txt`). Library versions are taken from the release dependency tree.

## Data and models

**LOINC 2.83** (with the German variant de-DE), LOINC license: `LOINC-License-5.8.txt`
This material contains content from LOINC (http://loinc.org). LOINC is copyright © Regenstrief Institute, Inc. and the
Logical Observation Identifiers Names and Codes (LOINC) Committee and is available at no cost under the license at
http://loinc.org/license. LOINC® is a registered United States trademark of Regenstrief Institute, Inc.
Used in `loinc_labor.tsv.gz` (active laboratory terms without third-party copyright notice; field names and contents
unchanged, built with `tools/build_loinc_asset.py`) and `loinc.csv` (codes with their LONG_COMMON_NAME).

**UCUM**, UCUM license: `UCUM-License.txt`
Copyright (c) Regenstrief Institute, Inc. All rights reserved. Licensed under the UCUM License,
https://unitsofmeasure.org/license, without warranties of any kind.
The columns `EXAMPLE_UCUM_UNITS` of `loinc_labor.tsv.gz` and `ucum` of `loinc.csv` contain UCUM codes. `Ucum.kt` is an own implementation of
a subset of the grammar.

**Table of lab value names** (`mapping.csv`)
Names, units and many of the reference ranges were collected from publicly available service directories of
German-speaking laboratories and hospitals. The assignment to parameters and the conversion factors were added by this
project. English test names (`EnglishTests.kt`) are general medical terms and were not taken from any directory. The table only serves to recognize rows of a report. The laboratories are not involved in this project and have
not reviewed the table. If you hold rights to an entry and object to its use, please use the form linked in the README.

**PaddleOCR PP-OCRv5 mobile**, ONNX conversion from RapidOCR v3.10.0, Apache-2.0: `Apache-2.0.txt`
Copyright (c) 2016 PaddlePaddle Authors. Copyright (c) 2021 RapidOCR Authors.
https://github.com/PaddlePaddle/PaddleOCR, https://github.com/RapidAI/RapidOCR
Unmodified files, downloaded from `https://www.modelscope.cn/models/RapidAI/RapidOCR/resolve/v3.10.0/` + path:

- `ch_PP-OCRv5_det_mobile.onnx`
  path `onnx/PP-OCRv5/det/ch_PP-OCRv5_det_mobile.onnx`
  SHA-256 `4d97c44a20d30a81aad087d6a396b08f786c4635742afc391f6621f5c6ae78ae`
- `latin_PP-OCRv5_rec_mobile.onnx`
  path `onnx/PP-OCRv5/rec/latin_PP-OCRv5_rec_mobile.onnx`
  SHA-256 `b20bd37c168a570f583afbc8cd7925603890efbcdc000a59e22c269d160b5f5a`
- `latin_dict.txt`
  path `paddle/PP-OCRv5/rec/latin_PP-OCRv5_rec_mobile/ppocrv5_latin_dict.txt`
  SHA-256 `3c0a8a79b612653c25f765271714f71281e4e955962c153e272b7b8c1d2b13ff`

## Android libraries (in the APK)

**AndroidX** (Health Connect client 1.1.0; Compose BOM 2025.10.01 with Material 3 and material-icons-core;
Activity Compose 1.11.0; Lifecycle 2.9.4; DocumentFile 1.0.1; CameraX 1.4.2; concurrent-futures 1.2.0; and the
AndroidX libraries they need), Apache-2.0: `Apache-2.0.txt`
Copyright The Android Open Source Project.

**libyuv** (inside CameraX), BSD: `BSD-libyuv.txt`
Copyright 2011 The LibYuv Project Authors.

**Protocol Buffers** (inside the Health Connect client), BSD-3-Clause: `BSD-protobuf.txt`
Copyright 2008 Google Inc.

**Kotlin standard library 2.2.20**, Apache-2.0: `Apache-2.0.txt`, notice: `Kotlin-NOTICE.txt`
Copyright 2010-2024 JetBrains s.r.o and respective authors and developers.

**kotlinx.coroutines 1.10.2, kotlinx.serialization 1.7.3, JetBrains annotations 23.0.0**, Apache-2.0: `Apache-2.0.txt`
By JetBrains.

**Guava 33.4.0-android** (with failureaccess), **Error Prone annotations, J2ObjC annotations, AutoValue
annotations, JSR-305 annotations, JSpecify**, Apache-2.0: `Apache-2.0.txt`
By the respective authors (Google and others).

**Checker Framework qualifiers 3.43.0**, MIT: `MIT-checker-qual.txt`
Copyright 2004-present by the Checker Framework developers.

**PDFBox-Android 2.0.27.0**, Apache-2.0 with further notices: `PdfBox-Android.txt`, `Apache-2.0.txt`
https://github.com/TomRoush/PdfBox-Android. Based on Apache PDFBox, Copyright 2014 The Apache Software Foundation.

**Liberation Sans Regular 2.1.5** (inside PDFBox-Android), SIL Open Font License 1.1: `OFL-LiberationFonts.txt`
Digitized data copyright (c) 2010 Google Corporation. Copyright (c) 2012 Red Hat, Inc.

**Bouncy Castle 1.72** (via PDFBox-Android), Bouncy Castle Licence: `BouncyCastle.txt`
Copyright (c) 2000-2022 The Legion of the Bouncy Castle Inc.

**ONNX Runtime Android 1.24.3**, MIT: `MIT-ONNXRuntime.txt`, its own third-party list:
`ONNXRuntime-ThirdPartyNotices.txt`
Copyright (c) Microsoft Corporation. https://github.com/microsoft/onnxruntime

## Test libraries (not in the APK)

org.json (JSON license), JUnit 4.13.2 (EPL-1.0), AndroidX Test (Apache-2.0).

## Included source code

**OpenVitals / health-calculations**, GNU AGPL-3.0, https://github.com/Hale-MTU/health-calculations,
commit `eeba4382092252d3b7d24e373c1b8404d47c7615`. Copyright: the authors of that project. The files in
`app/src/main/java/tech/mmarca/healthcalculations/` and `app/src/test/java/tech/mmarca/healthcalculations/` are
unmodified apart from a comment header. See `third_party/health-calculations/NOTICE.md`.
The user interface in `BodyEnergyUi.kt` is original code modelled on the OpenVitals view.
