// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

data class AppRelease(val version:String,val url:String,val page:String,val notes:String,val bytes:Long,val sha256:String?=null)
object AppUpdates {
    const val API="https://api.github.com/repos/ForXd/pocket-live/releases/latest"
    private const val ROOT="https://github.com/ForXd/pocket-live/releases"
    private fun version(raw:String):List<Int>? = Regex("v?(0|[1-9][0-9]{0,5})\\.(0|[1-9][0-9]{0,5})\\.(0|[1-9][0-9]{0,5})")
        .matchEntire(raw)?.groupValues?.drop(1)?.map { it.toInt() }
    fun newer(candidate:String,current:String):Boolean {
        val a=version(candidate) ?: return false;val b=version(current) ?: return false
        for(i in a.indices) if(a[i]!=b[i]) return a[i]>b[i]
        return false
    }
    fun parse(text:String,current:String):AppRelease? {
        val obj=JsonData.parse(text).asJsonObject
        if(obj.get("draft")?.asBoolean!=false || obj.get("prerelease")?.asBoolean!=false) return null
        val tag=obj.get("tag_name")?.asString ?: return null
        if(!newer(tag,current)) return null
        val number=tag.removePrefix("v")
        val page="$ROOT/tag/$tag"
        if(obj.get("html_url")?.asString!=page) throw UserError("更新页面不属于本项目")
        val name="pocket-live-$number-release.apk"
        val expected="$ROOT/download/$tag/$name"
        val asset=obj.getAsJsonArray("assets")?.map { it.asJsonObject }?.singleOrNull {
            it.get("name")?.asString==name && it.get("state")?.asString=="uploaded"
        } ?: throw UserError("新版安装包尚未准备好，请稍后重试")
        if(asset.get("browser_download_url")?.asString!=expected) throw UserError("更新下载地址无效")
        val size=asset.get("size")?.asLong ?: 0
        if(size !in 1..50_000_000L) throw UserError("更新包大小不符合预期")
        val digest=asset.get("digest")?.takeUnless { it.isJsonNull }?.asString?.removePrefix("sha256:")?.lowercase()
        return AppRelease(number,expected,page,obj.get("body")?.takeUnless { it.isJsonNull }?.asString.orEmpty().take(2000),size,digest)
    }
    fun validateDownload(release:AppRelease) {
        if(version(release.version)==null || release.url!="$ROOT/download/v${release.version}/pocket-live-${release.version}-release.apk" || release.page!="$ROOT/tag/v${release.version}") throw UserError("更新地址不属于本项目")
        if(release.bytes !in 1..12_000_000L) throw UserError("安装包超过 12 MB 更新预算")
        if(release.sha256?.matches(Regex("[0-9a-f]{64}"))!=true) throw UserError("发布记录缺少 SHA-256，请重新检查更新")
    }
    fun storeDownload(release:AppRelease):String=com.google.gson.JsonObject().apply {
        addProperty("version",release.version);addProperty("url",release.url);addProperty("page",release.page)
        addProperty("bytes",release.bytes);addProperty("sha256",release.sha256)
    }.toString()
    fun restoreDownload(json:String):AppRelease {
        val obj=JsonData.parse(json).asJsonObject
        return AppRelease(obj.get("version").asString,obj.get("url").asString,obj.get("page").asString,"",obj.get("bytes").asLong,obj.get("sha256").asString).also(::validateDownload)
    }

}
