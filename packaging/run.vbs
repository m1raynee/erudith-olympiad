Option Explicit

Dim fso, shell, baseDir, javaPath, appPath, commandLine

Set fso = CreateObject("Scripting.FileSystemObject")
Set shell = CreateObject("WScript.Shell")

baseDir = fso.GetParentFolderName(WScript.ScriptFullName)
appPath = fso.BuildPath(baseDir, "app\erudith-test.jar")
javaPath = fso.BuildPath(baseDir, "runtime\bin\javaw.exe")

If Not fso.FileExists(appPath) Then
    MsgBox "Application file not found: " & appPath, vbCritical, "Erudith"
    WScript.Quit 1
End If

If Not fso.FileExists(javaPath) Then
    javaPath = "javaw.exe"
End If

commandLine = """" & javaPath & """ -jar """ & appPath & """"
shell.CurrentDirectory = baseDir

On Error Resume Next
shell.Run commandLine, 0, False
If Err.Number <> 0 Then
    MsgBox "Could not start Java: " & Err.Description, vbCritical, "Erudith"
    WScript.Quit 1
End If
On Error GoTo 0
