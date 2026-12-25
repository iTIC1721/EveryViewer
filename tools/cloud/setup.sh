#!/bin/bash
# Setup script of the Claude cloud environment (claude.ai/code > environment > Setup script; paste it whole).
# The environment also needs dl.google.com among its allowed domains, and the variable
# ANDROID_HOME=/opt/android-sdk. Runs as root before the session, is cached for a couple of days,
# and has to end within five minutes to be cached (it takes about one).
set -e
export ANDROID_HOME=/opt/android-sdk
TOOLS=$ANDROID_HOME/cmdline-tools/latest

if [ ! -x $TOOLS/bin/sdkmanager ]; then
  t=$(mktemp -d)
  curl -fsSL --retry 3 -o $t/tools.zip https://dl.google.com/android/repository/commandlinetools-linux-17093898_latest.zip
  echo "004febf4fc1c08a429c3a8bb9811ce5b48c69652  $t/tools.zip" | sha1sum -c
  unzip -q $t/tools.zip -d $t
  mkdir -p $ANDROID_HOME/cmdline-tools
  mv $t/cmdline-tools $TOOLS
  rm -r $t
fi
(yes || true) | $TOOLS/bin/sdkmanager --licenses > /dev/null
$TOOLS/bin/sdkmanager "platform-tools" "platforms;android-37.0" "build-tools;36.0.0" \
  "emulator" "system-images;android-30;aosp_atd;x86_64" "system-images;android-35;aosp_atd;x86_64"

# Maven Central turns the cloud's shared address away (404 and 429 for files it has): use Google's mirror of it.
mkdir -p ~/.gradle/init.d
cat > ~/.gradle/init.d/central-mirror.gradle <<'G'
def swap = { repo ->
    if (repo instanceof MavenArtifactRepository && repo.url.host in ['repo.maven.apache.org', 'repo1.maven.org'])
        repo.url = uri('https://maven-central.storage-download.googleapis.com/maven2/')
}
beforeSettings { s ->
    s.pluginManagement.repositories.configureEach(swap)
    s.dependencyResolutionManagement.repositories.configureEach(swap)
}
// Robolectric downloads Android itself, not through Gradle.
allprojects {
    tasks.withType(Test).configureEach {
        systemProperty 'robolectric.dependency.repo.url', 'https://maven-central.storage-download.googleapis.com/maven2'
    }
}
G
