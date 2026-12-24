# InkSync Notes.
# The app is small and ships to one person, so its own classes stay intact rather than
# risking a class that R8 strips and only shows up as a crash at runtime.
-keep class com.ramez.inksync.** { *; }
-keepattributes *Annotation*
-keepattributes SourceFile,LineNumberTable
# PDFBox (used only to read the words out of a PDF for search) pulls in desktop-only classes that
# Android does not have. They are never reached on the device, so R8 is told to leave them alone
# instead of failing the release build on them.
-keep class com.tom_roush.pdfbox.** { *; }
-dontwarn com.tom_roush.pdfbox.**
-dontwarn org.apache.**
-dontwarn javax.xml.stream.**
-dontwarn java.awt.**
-dontwarn javax.imageio.**
