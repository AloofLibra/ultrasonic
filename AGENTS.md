After changing stuff, always first run ./gradlew -Pqc ktlint (will reformat all safe lint issues, thats wanted)  , then check ./gradlew ciTest testDebugUnitTest ./gradlew -Pqc detekt
