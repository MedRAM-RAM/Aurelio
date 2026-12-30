# No reflection-based libraries; default optimize rules are sufficient.

# libtorrent's native code calls back into these by name.
-keep class org.libtorrent4j.swig.** { *; }
