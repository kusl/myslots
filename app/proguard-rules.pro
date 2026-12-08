# Keep class and method names so stack traces in bug reports are readable without a mapping
# file. R8 still removes unused code and resources.
-dontobfuscate
-keepattributes SourceFile,LineNumberTable
