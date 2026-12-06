# The engines find parts of these libraries by name (security providers,
# reflection), and the JPEG 2000 decoder is called back from native code;
# they are kept whole, and everything else is shrunk. The Go
# binding keeps its own classes through the consumer rules of the gmrtd module.
-keep class org.bouncycastle.** { *; }
-keep class org.jmrtd.** { *; }
-keep class net.sf.scuba.** { *; }
-keep class org.ejbca.** { *; }
-keep class com.gemalto.jp2.** { *; }
-dontwarn org.bouncycastle.**
-dontwarn org.jmrtd.**
-dontwarn net.sf.scuba.**
-dontwarn org.ejbca.**
