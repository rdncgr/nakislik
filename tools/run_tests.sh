#!/bin/bash
# Okuyucu testlerini JUnit ile doğrudan çalıştırır. Gradle'ın test işçisi, kullanıcı klasöründeki
# "ç" yüzünden bu bilgisayarda başlamıyor. Önce: gradlew.bat compileDebugUnitTestKotlin
cd "$(dirname "$0")/.."
jar() { cygpath -ws "$(find "$(cygpath "$USERPROFILE")/.gradle/caches/modules-2" -name "$1" 2>/dev/null | head -1)"; }
java -Dstdout.encoding=UTF-8 -cp "app/build/tmp/kotlin-classes/debug;app/build/tmp/kotlin-classes/debugUnitTest;app/src/test/resources;$(jar 'kotlin-stdlib-2.0.21.jar');$(jar junit-4.13.2.jar);$(jar hamcrest-core-1.3.jar);$(jar json-20240303.jar)" \
  org.junit.runner.JUnitCore com.vp3viewer.app.FormatsTest com.vp3viewer.app.DriveSyncTest com.vp3viewer.app.DeviceScannerTest com.vp3viewer.app.FileOpsTest com.vp3viewer.app.ComposeTest com.vp3viewer.app.FolderTreeTest com.vp3viewer.app.GuidesTest
