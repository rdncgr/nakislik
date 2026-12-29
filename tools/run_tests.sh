#!/bin/bash
# Okuyucu testlerini JUnit ile doğrudan çalıştırır. Gradle'ın test işçisi, kullanıcı klasöründeki
# "ç" yüzünden bu bilgisayarda başlamıyor. Önce: gradlew.bat compileDebugUnitTestKotlin
cd "$(dirname "$0")/.."
jar() { cygpath -ws "$(find "$(cygpath "$USERPROFILE")/.gradle/caches/modules-2" -name "$1" 2>/dev/null | head -1)"; }
java -Dstdout.encoding=UTF-8 -cp "app/build/tmp/kotlin-classes/debug;app/build/tmp/kotlin-classes/debugUnitTest;app/src/test/resources;$(jar 'kotlin-stdlib-2.0.21.jar');$(jar junit-4.13.2.jar);$(jar hamcrest-core-1.3.jar);$(jar json-20240303.jar);app/build/intermediates/compile_and_runtime_not_namespaced_r_class_jar/debug/processDebugResources/R.jar" \
  org.junit.runner.JUnitCore com.rdncgr.nakislik.FormatsTest com.rdncgr.nakislik.DriveSyncTest com.rdncgr.nakislik.DeviceScannerTest com.rdncgr.nakislik.FileOpsTest com.rdncgr.nakislik.ComposeTest com.rdncgr.nakislik.FolderTreeTest com.rdncgr.nakislik.GuidesTest
