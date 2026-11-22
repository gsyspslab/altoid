# Design Notes

I want to build a java-based app, preferably compatible with lower versions of Java, but this shouldn't impact the features - for instance if supporting an older version of Java means I can't use a newer feature, then we should consider the value of that feature.  The lowest version of Java I want to support is 11.  The version available on my development environment is:

```bash
openjdk version "21.0.13.0.2" 2026-10-22
OpenJDK Runtime Environment Homebrew (build 21.0.13.0.2)
OpenJDK 64-Bit Server VM Homebrew (build 21.0.13.0.2, mixed mode, sharing)
```

The app should present a lightweight web-based interface.  For the initial POC, we can ignore any login requirements, but keep the design in a way that will allow a security login later (no profiles needed, just a simple login).

The app should have a very simple startup process, no complex command-line options.  This doesn't mean it shouldn't have configuration options, but they should be provided in a config/properties file.  I want a single command from the command line to start the app - it should be possible to kill the app with a simple CTRL-C keypress.

* The name for the application is "altoid"
* The app, as it's Java-based, should be able to run on any O/S, so nothing O/S specific should be used.
* The design specification for the app can be found at "./devnotes/Config Change Monitor Spec.md" in this application folder.
    - not mentioned in the spec: the app should have a database back end, preferably SQLite so that it is as self-contained as possible.
    - A simple light/dark mode option should be available - presented in an iOS-style toggle button in the top right of the screen.
* Libraries (Platform SDK for Java) can be found in "./libs/java-platform-sdk"
* There is a local Genesys Engage environment available at 192.168.2.194, with a Config Server running on port 4050.  The user is "default" with a password of "password".