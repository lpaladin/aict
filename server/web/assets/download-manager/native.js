(function () {
  var env = android.os.Environment;
  var publicDir = env.getExternalStoragePublicDirectory(env.DIRECTORY_DOWNLOADS);
  var privateDir = context.getExternalFilesDir(env.DIRECTORY_DOWNLOADS);
  var base = args.root === "system" ? publicDir : args.root === "aict" ? privateDir : null;

  function validName(name) {
    return typeof name === "string" && name !== "" && name !== "." && name !== ".."
      && !/[\/\\\u0000-\u001f]/.test(name);
  }

  function child(parent, name) {
    if (!validName(name)) throw Error("文件名无效");
    var file = new java.io.File(parent, name);
    if (!file.getCanonicalFile().equals(file.getAbsoluteFile())) throw Error("无法访问链接文件");
    return file;
  }

  function pending(file) {
    return /\.http-resume$/.test(String(file.getName())) ||
      new java.io.File(String(file.getPath()) + ".http-resume").exists();
  }

  function metadata(file) {
    return {name: String(file.getName()), folder: file.isDirectory(),
      bytes: Number(file.length()), modified: Number(file.lastModified())};
  }

  if (!base) throw Error("下载位置不可用");
  var directory = base.getCanonicalFile();
  for (var i = 0; i < args.parts.length; i++) directory = child(directory, args.parts[i]);

  if (args.action === "list") {
    if (!directory.exists() && !args.parts.length) return [];
    var entries = directory.listFiles();
    if (entries === null) throw Error("无法读取此目录，请检查 AICT 的文件访问权限");
    var result = [];
    for (var j = 0; j < entries.length; j++) {
      var entry = entries[j];
      if (entry.getCanonicalFile().equals(entry.getAbsoluteFile())
          && (entry.isDirectory() || (entry.isFile() && !pending(entry)))) result.push(metadata(entry));
    }
    return result;
  }

  var file = child(directory, args.name);
  if (!file.isFile() || pending(file)) throw Error("文件已移走或仍在下载，请刷新");
  if (args.action === "open") {
    var uri = Packages.androidx.core.content.FileProvider.getUriForFile(
      context, String(context.getPackageName()) + ".fileprovider", file);
    var mime = context.getContentResolver().getType(uri);
    var intent = new android.content.Intent(android.content.Intent.ACTION_VIEW)
      .setDataAndType(uri, mime || "application/octet-stream")
      .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
        | android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
    try {
      context.startActivity(intent);
    } catch (error) {
      if (String(error).indexOf("ActivityNotFoundException") !== -1) throw Error("手机上没有可打开此文件的应用");
      throw error;
    }
    return true;
  }

  if (Number(file.length()) !== args.bytes || Number(file.lastModified()) !== args.modified) {
    throw Error("文件已变化，请刷新后重试");
  }
  if (args.action === "rename") {
    var target = child(directory, args.newName);
    if (target.equals(file)) return true;
    if (target.exists() || pending(target)) throw Error("已有同名文件，请换一个名称");
    java.nio.file.Files.move(file.toPath(), target.toPath());
    if (args.root === "system") android.media.MediaScannerConnection.scanFile(
      context, [String(file.getPath()), String(target.getPath())], null, null);
    return true;
  }
  if (args.action === "delete") {
    if (!file.delete()) throw Error("无法删除文件");
    if (args.root === "system") android.media.MediaScannerConnection.scanFile(
      context, [String(file.getPath())], null, null);
    return true;
  }
  throw Error("不支持此操作");
})();
