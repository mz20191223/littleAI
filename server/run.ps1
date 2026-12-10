# 启动后端：JDK、Maven、依赖仓库、临时目录全部在 D 盘，且路径不含中文
# 用法：在 server 目录下  powershell -ExecutionPolicy Bypass -File .\run.ps1

$ErrorActionPreference = 'Stop'

$env:JAVA_HOME  = 'D:\dev\jdk21'
$env:MAVEN_HOME = 'D:\dev\maven'
$env:PATH = "$env:JAVA_HOME\bin;$env:MAVEN_HOME\bin;$env:PATH"

# C 盘空间紧张，编译临时文件也放 D 盘
$env:TEMP = 'D:\dev\temp'
$env:TMP  = $env:TEMP
New-Item -ItemType Directory -Force -Path $env:TEMP | Out-Null

# 依赖仓库在 D:\dev\m2（见 D:\dev\maven-settings.xml）
mvn -s 'D:\dev\maven-settings.xml' -f "$PSScriptRoot\pom.xml" spring-boot:run
