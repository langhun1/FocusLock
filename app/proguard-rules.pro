# ---- 专注锁 ProGuard / R8 规则 ----

# 便于崩溃日志定位行号
-keepattributes SourceFile,LineNumberTable
-keepattributes RuntimeVisibleAnnotations,AnnotationDefault

# 保持入口组件（AGP 默认已 keep Manifest 声明的组件；这里兜底）
-keep class com.focuslock.app.MainActivity { *; }
-keep class com.focuslock.app.focus.FocusActivity { *; }
-keep class com.focuslock.app.focus.FocusService { *; }
-keep class com.focuslock.app.lock.LockAccessibilityService { *; }
