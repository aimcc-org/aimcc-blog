#!/usr/bin/env python3
"""按角色清单去 pixiv 搜图，下载原图后打成一个 zip。

运行在 GitHub Actions 的海外机器上（国内服务器连不上 pixiv）。
产出两样东西，放在输出目录里：
  - manifest.json  每张图的元信息（角色、作品名、作者、pixiv 链接、文件名）
  - <角色 id>/<作品 id>.<扩展名>  原图
最后由 character-fetch.yml 把整个目录压成 zip 传到 Release。

登录凭证从环境变量 PIXIV_PHPSESSID 读取，不写在任何文件里。
"""

import argparse
import json
import os
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import zipfile

PIXIV_REFERER = "https://www.pixiv.net/"
SEARCH_URL = "https://www.pixiv.net/ajax/search/artworks/"
ORIGINAL_EXTENSIONS = ["jpg", "png"]
# 缩略图地址里日期目录的起点：…/img-master/img/2026/12/08/…
DATE_DIR_MARKER = "/img/"
# 单张原图上限，超过的跳过（pixiv 个别原图几十 MB，没必要进中转仓）
MAX_IMAGE_BYTES = 15 * 1024 * 1024
# 每次请求之间的间隔，避免触发风控
REQUEST_INTERVAL_SECONDS = 2
REQUEST_TIMEOUT_SECONDS = 30
# 请求线上角色清单的超时：接口不可用时本次任务停止，不使用旧清单
CHARACTERS_API_TIMEOUT_SECONDS = 20


def build_headers(session_id):
    headers = {}
    headers["User-Agent"] = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
    headers["Accept"] = "application/json"
    headers["Referer"] = PIXIV_REFERER
    headers["X-User-Timezone-Id"] = "Asia/Shanghai"
    if session_id != "":
        headers["Cookie"] = "PHPSESSID=" + session_id
    return headers


def http_get_full(url, headers):
    """发一次 GET，返回 (HTTP 状态码, 响应内容)。"""
    request = urllib.request.Request(url, headers=headers)
    with urllib.request.urlopen(request, timeout=REQUEST_TIMEOUT_SECONDS) as response:
        return response.status, response.read()


def http_get(url, headers):
    """发一次 GET，返回响应内容；非 200 直接抛异常，由调用方决定怎么处理。"""
    _, content = http_get_full(url, headers)
    return content


def search(session_id, tag):
    """搜一页（48 条左右），返回作品列表。"""
    encoded = urllib.parse.quote(tag, safe="")
    params = {}
    params["word"] = tag
    params["order"] = "date_d"
    params["mode"] = "safe"
    params["p"] = "1"
    params["s_mode"] = "s_tag"
    params["type"] = "illust_and_ugoira"
    params["lang"] = "ja"
    url = SEARCH_URL + encoded + "?" + urllib.parse.urlencode(params)
    status, body = http_get_full(url, build_headers(session_id))
    data = json.loads(body.decode("utf-8"))
    if data.get("error"):
        message = data.get("message", "")
        raise RuntimeError("pixiv 搜索接口返回错误：" + str(message))
    body_data = data.get("body", {})
    result = body_data.get("illustManga", {})
    # pixiv 把作品列表放在 data 字段里；total 是这个标签下的作品总数
    items = result.get("data", [])
    if len(items) == 0:
        # 一条都没有时把原始返回的开头打出来，用来判断是被限制还是返回格式变了
        print("  [诊断] HTTP %d，返回 %d 字节，开头：%s" % (status, len(body), body[:600].decode("utf-8", "ignore")))
    return items


def is_acceptable(item):
    """过滤掉 R-18、动图和多页漫画，只留普通插画。AI 生成的作品不过滤，照常参与挑选。"""
    # xRestrict：0 全年龄，1 R-18，2 R-18G
    if item.get("xRestrict", 0) != 0:
        return False
    # illustType：0 插画，1 动图，2 多页漫画；动图的原图是另一套地址，这里不取
    if item.get("illustType", 0) != 0:
        return False
    return True


def pick(items, limit, tag, seen_ids):
    """从一页结果里选出要下载的作品。

    接口默认按“最新”排序，最新作品里有不少是多人合集或只是顺带画到这个角色。
    这里优先选「角色标签排在第一位」的作品，也就是这张图主要画的就是这个角色；
    同分的话保持原来的新旧顺序。同一个作品已经给别的角色下载过就不再选。
    """
    acceptable = []
    for item in items:
        if item.get("id") in seen_ids:
            continue
        if not is_acceptable(item):
            continue
        acceptable.append(item)

    main_subject = []
    others = []
    for item in acceptable:
        names = tag_names(item)
        if len(names) > 0 and names[0] == tag:
            main_subject.append(item)
        else:
            others.append(item)

    ordered = []
    ordered.extend(main_subject)
    ordered.extend(others)
    picked = []
    for item in ordered:
        if len(picked) >= limit:
            break
        picked.append(item)
    return picked


def original_base_url(item):
    """从缩略图地址推出原图地址（不含扩展名）。

    缩略图：https://i.pximg.net/c/250x250_80_a2/img-master/img/2026/12/08/11/30/10/153020047_p0_square1200.jpg
    原图：  https://i.pximg.net/img-original/img/2026/12/08/11/30/10/153020047_p0
    两者的日期目录相同，只有 img-master 和 img-original 这一段不一样。
    """
    thumb_url = item.get("url", "")
    position = thumb_url.find(DATE_DIR_MARKER)
    if position < 0:
        return ""
    date_dir = thumb_url[position:]
    slash = date_dir.rfind("/")
    if slash < 0:
        return ""
    return "https://i.pximg.net/img-original/" + date_dir[:slash].lstrip("/") + "/" + str(item["id"]) + "_p0"


def download_original(base_url, headers):
    """逐个扩展名尝试，返回 (图片内容, 扩展名, 失败说明)；都失败时图片内容为 None。"""
    failures = []
    for extension in ORIGINAL_EXTENSIONS:
        url = base_url + "." + extension
        try:
            content = http_get(url, headers)
        except urllib.error.HTTPError as error:
            failures.append("%s 返回 HTTP %d" % (extension, error.code))
            continue
        if len(content) > MAX_IMAGE_BYTES:
            raise RuntimeError("原图超过 %d MB，跳过" % (MAX_IMAGE_BYTES // 1024 // 1024))
        return content, extension, ""
    return None, "", "；".join(failures)


def tag_names(item):
    names = []
    for tag in item.get("tags", []):
        # 实测返回的是字符串数组；兼容一下 {tag: ...} 对象的写法
        if isinstance(tag, dict):
            name = tag.get("tag", "")
        else:
            name = str(tag)
        if name != "":
            names.append(name)
    return names


def process_character(character, limit, session_id, dry_run, out_dir, seen_ids):
    """处理一个角色：搜索 → 筛选 →（非试跑时）下载。返回 (保存的条目列表, 接口返回条数, 过滤后合格张数)。"""
    tag = character["tag"]
    # 主标签搜不到时，依次试备用标签，用第一个有结果的
    tags_to_try = [tag]
    tags_to_try.extend(character.get("alt_tags", []))
    items = []
    matched_tag = ""
    for candidate_tag in tags_to_try:
        items = search(session_id, candidate_tag)
        if len(tags_to_try) > 1:
            print("  标签「%s」返回 %d 条" % (candidate_tag, len(items)))
        if len(items) > 0:
            matched_tag = candidate_tag
            break
        time.sleep(REQUEST_INTERVAL_SECONDS)
    candidates = pick(items, limit, matched_tag, seen_ids)
    for item in candidates:
        seen_ids.add(item.get("id"))
    saved = []
    if dry_run:
        return saved, len(items), len(candidates)

    os.makedirs(os.path.join(out_dir, character["id"]), exist_ok=True)
    for item in candidates:
        # 把候选图的名字和标签打出来，方便核对搜到的是不是这个角色
        print("  候选 #%s %s | 标签：%s" % (item.get("id"), item.get("title", "")[:24], " ".join(tag_names(item)[:6])))
        time.sleep(REQUEST_INTERVAL_SECONDS)
        base_url = original_base_url(item)
        if base_url == "":
            print("  下载失败 作品 %s：从缩略图地址推不出原图地址（%s）" % (item.get("id"), item.get("url", "")))
            continue
        content = None
        extension = ""
        failure_note = ""
        try:
            content, extension, failure_note = download_original(base_url, build_headers(session_id))
        except Exception as error:
            print("  下载失败 作品 %s：%s" % (item.get("id"), error))
            continue
        if content is None:
            print("  下载失败 作品 %s：%s（%s）" % (item.get("id"), failure_note, base_url))
            continue
        file_name = str(item["id"]) + "." + extension
        file_path = os.path.join(out_dir, character["id"], file_name)
        with open(file_path, "wb") as file:
            file.write(content)

        entry = {}
        entry["file"] = character["id"] + "/" + file_name
        entry["character_id"] = character["id"]
        entry["character_name"] = character["name"]
        entry["series"] = character["series"]
        entry["pixiv_id"] = item["id"]
        entry["title"] = item.get("title", "")
        entry["author"] = item.get("userName", "")
        entry["page_url"] = "https://www.pixiv.net/artworks/" + str(item["id"])
        entry["tags"] = tag_names(item)
        saved.append(entry)
        print("  已保存 #%s %s（%s，%.1f MB）" % (item["id"], entry["title"][:30], entry["author"], len(content) / 1024 / 1024))
    return saved, len(items), len(candidates)


def load_characters_from_api(url):
    """请求线上角色清单，返回 [{"id","name","series","tag"}]。

    返回 None 表示请求失败或接口响应格式不对；返回空列表表示没有启用角色。
    """
    request = urllib.request.Request(url, headers={"Accept": "application/json"})
    try:
        with urllib.request.urlopen(request, timeout=CHARACTERS_API_TIMEOUT_SECONDS) as response:
            body = response.read()
    except Exception as error:
        print("角色清单接口请求失败：%s" % error)
        return None

    try:
        data = json.loads(body.decode("utf-8"))
    except Exception as error:
        print("角色清单接口返回的不是 JSON：%s" % error)
        return None

    if not isinstance(data, dict):
        print("角色清单接口返回格式不正确：顶层不是对象")
        return None

    if data.get("code") != 200:
        print("角色清单接口返回异常：code=%s，message=%s" % (data.get("code"), data.get("message")))
        return None

    items = data.get("data")
    if not isinstance(items, list):
        print("角色清单接口没有返回 data 数组")
        return None

    characters = []
    for item in items:
        if not isinstance(item, dict):
            print("  跳过格式不正确的角色记录：%s" % item)
            continue
        character = {}
        # 线上字段叫 code（角色代号），脚本内部统一用 id，和图包里的目录名对得上
        character["id"] = item.get("code", "")
        character["name"] = item.get("name", "")
        character["series"] = item.get("series", "")
        character["tag"] = item.get("searchTag", "")
        if character["id"] == "" or character["tag"] == "":
            print("  跳过不合格的角色记录：%s" % item)
            continue
        characters.append(character)

    print("从线上取到 %d 个启用角色" % len(characters))
    return characters


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--characters-url", default=os.environ.get("CHARACTERS_URL", ""),
                        help="线上启用角色清单接口；必须配置，不会读取本地角色文件")
    parser.add_argument("--out", default="out", help="输出目录")
    parser.add_argument("--limit", type=int, default=3, help="每个角色最多取几张")
    parser.add_argument("--only", default="", help="只处理 id 包含该关键字的角色，用于试跑")
    parser.add_argument("--dry-run", action="store_true", help="只搜索不下载，用来验证登录和标签")
    args = parser.parse_args()

    if args.characters_url == "":
        print("缺少环境变量 CHARACTERS_URL 或参数 --characters-url，无法取得角色清单")
        return 2

    print("角色清单来源：%s" % args.characters_url)
    characters = load_characters_from_api(args.characters_url)
    if characters is None:
        print("线上角色清单获取失败，本次停止抓图")
        return 1

    if len(characters) == 0:
        print("线上没有启用角色，本次跳过抓图")
        return 0

    session_id = os.environ.get("PIXIV_PHPSESSID", "")
    if session_id == "":
        print("缺少环境变量 PIXIV_PHPSESSID，无法登录 pixiv")
        return 2

    manifest = []
    total_saved = 0
    failed_characters = []
    # 记录本次已经下载过的作品编号，避免同一张图出现在两个角色下
    seen_ids = set()
    for character in characters:
        if args.only != "" and args.only not in character["id"]:
            continue
        print("搜索 %s（%s）…" % (character["name"], character["tag"]))
        try:
            saved, result_count, acceptable_count = process_character(character, args.limit, session_id, args.dry_run, args.out, seen_ids)
        except Exception as error:
            print("  失败：%s" % error)
            failed_characters.append(character["name"])
            continue
        manifest.extend(saved)
        total_saved += len(saved)
        print("  接口返回 %d 条，过滤后合格 %d 张，本次取用 %d 张" % (result_count, acceptable_count, len(saved)))
        time.sleep(REQUEST_INTERVAL_SECONDS)

    print("")
    print("==== 汇总 ====")
    print("角色数 %d，保存图片 %d 张，失败角色 %d 个" % (len(characters), total_saved, len(failed_characters)))
    for name in failed_characters:
        print("  失败：" + name)

    if args.dry_run:
        return 0
    if total_saved == 0:
        print("一张图都没抓到，不打包，让任务以失败告终")
        return 1

    manifest_path = os.path.join(args.out, "manifest.json")
    with open(manifest_path, "w", encoding="utf-8") as file:
        json.dump(manifest, file, ensure_ascii=False, indent=2)

    zip_path = "characters.zip"
    with zipfile.ZipFile(zip_path, "w", zipfile.ZIP_DEFLATED) as archive:
        for root_dir, _, files in os.walk(args.out):
            for file_name in files:
                file_path = os.path.join(root_dir, file_name)
                archive.write(file_path, os.path.relpath(file_path, args.out))
    zip_mb = os.path.getsize(zip_path) / 1024 / 1024
    print("已打包 %s（%.1f MB）" % (zip_path, zip_mb))
    return 0


if __name__ == "__main__":
    sys.exit(main())
