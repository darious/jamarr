# Stage 1 POC: no custom release shrinking rules yet.

# jUPnP uses reflection (annotations, XML binding). Keep it whole.
-keep class org.jupnp.** { *; }
-keepclassmembers class org.jupnp.** { *; }
-keep class org.slf4j.** { *; }
-dontwarn org.osgi.**
-dontwarn javax.annotation.**
-dontwarn org.jupnp.**

# jUPnP's Jetty/servlet transport (org.jupnp.transport.impl.jetty, the servlet
# stream server) stays in the jar but never runs: the app's
# JamarrUpnpServiceConfiguration uses the app's own socket client and server
# (com.jamarr.android.upnp.transport), and Jetty/javax.servlet are not
# dependencies. Their references are expected to be missing.
-dontwarn org.eclipse.jetty.**
-dontwarn javax.servlet.**
