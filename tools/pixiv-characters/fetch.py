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
PUSHED_CHECK_TIMEOUT_SECONDS = 20
# 每个角色默认目标新图数与最大翻页深度（防无限翻页触发 429）
DEFAULT_FETCH_LIMIT = 30
DEFAULT_MAX_PAGES = 5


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


def search(session_id, tag, page=1):
    """搜指定页（每页约 48 条），返回作品列表。"""
    encoded = urllib.parse.quote(tag, safe="")
    params = {}
    params["word"] = tag
    params["order"] = "popular_d"
    params["mode"] = "safe"
    params["p"] = str(page)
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


def pick(items, tag, seen_ids):
    """从一页结果里选出所有要下载的作品。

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
    return ordered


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


def normalize_pixiv_id(value):
    """返回 Pixiv 编号的十进制字符串；无效编号返回 None。"""
    if value is None or isinstance(value, bool):
        return None
    text = str(value)
    if not text.isascii() or not text.isdecimal():
        return None
    pixiv_id = int(text)
    if pixiv_id <= 0:
        return None
    return str(pixiv_id)


def parse_fetch_limit(value):
    """把后端返回的 fetchLimit 规范成正整数；缺失或非法时回退默认值。"""
    if isinstance(value, bool) or value is None:
        return DEFAULT_FETCH_LIMIT
    try:
        limit = int(value)
    except (TypeError, ValueError):
        return DEFAULT_FETCH_LIMIT
    if limit <= 0:
        return DEFAULT_FETCH_LIMIT
    return limit


def search_character_candidates(character, session_id, seen_ids, pushed_check_url, max_pages):
    """按配额动态翻页搜索并过滤一个角色的未推送候选图。

    流程：从第 1 页起逐页搜索 → 过滤 R-18/动图/跨角色重复 → 调后端历史去重接口；
    凑够 character["fetch_limit"] 张新图、翻到底（接口返回空）或达到 max_pages 上限时停止。
    """
    target_limit = parse_fetch_limit(character.get("fetch_limit"))
    tags_to_try = [character["tag"]]
    tags_to_try.extend(character.get("alt_tags", []))

    matched_tag = ""
    first_page_items = []
    for candidate_tag in tags_to_try:
        first_page_items = search(session_id, candidate_tag, page=1)
        if len(tags_to_try) > 1:
            print("  标签「%s」第 1 页返回 %d 条" % (candidate_tag, len(first_page_items)))
        if len(first_page_items) > 0:
            matched_tag = candidate_tag
            break
        time.sleep(REQUEST_INTERVAL_SECONDS)

    selected = []
    role_seen_ids = set()
    total_results = 0
    total_acceptable = 0
    total_already_pushed = 0
    pages_fetched = 0
    history_check_ok = True

    if matched_tag == "":
        return {
            "character": character,
            "items": selected,
            "result_count": 0,
            "acceptable_count": 0,
            "already_pushed_count": 0,
            "pages_fetched": 0,
            "target_limit": target_limit,
            "history_check_ok": True,
        }

    for page in range(1, max_pages + 1):
        if page == 1:
            items = first_page_items
        else:
            time.sleep(REQUEST_INTERVAL_SECONDS)
            items = search(session_id, matched_tag, page=page)

        pages_fetched = page
        total_results += len(items)
        if len(items) == 0:
            print("  第 %d 页无更多结果，停止翻页" % page)
            break

        picked = pick(items, matched_tag, seen_ids)
        page_candidates = []
        page_pixiv_ids = []
        for item in picked:
            pixiv_id = normalize_pixiv_id(item.get("id"))
            if pixiv_id is None:
                print("  跳过编号无效的作品：%s" % item.get("id"))
                continue
            if pixiv_id in role_seen_ids:
                continue
            role_seen_ids.add(pixiv_id)
            page_candidates.append((pixiv_id, item))
            page_pixiv_ids.append(pixiv_id)

        total_acceptable += len(page_candidates)
        if len(page_pixiv_ids) == 0:
            print("  第 %d 页返回 %d 条，过滤后无新候选，继续翻页" % (page, len(items)))
            continue

        page_unpushed_ids = set(page_pixiv_ids)
        try:
            page_unpushed_ids, _, _ = load_unpushed_ids_from_api(pushed_check_url, page_pixiv_ids)
        except Exception as error:
            history_check_ok = False
            print("  [WARN] 第 %d 页历史记录查询失败，降级为不去重：%s" % (page, error))

        page_new_count = 0
        page_pushed_count = 0
        for pixiv_id, item in page_candidates:
            if pixiv_id not in page_unpushed_ids:
                page_pushed_count += 1
                continue
            if len(selected) >= target_limit:
                break
            selected.append(item)
            seen_ids.add(item.get("id"))
            page_new_count += 1

        total_already_pushed += page_pushed_count
        print("  第 %d 页：返回 %d 条，合格 %d 张，已推过 %d 张，本页选中 %d 张（累计 %d/%d）" %
              (page, len(items), len(page_candidates), page_pushed_count, page_new_count, len(selected), target_limit))

        if len(selected) >= target_limit:
            break

    return {
        "character": character,
        "items": selected,
        "result_count": total_results,
        "acceptable_count": total_acceptable,
        "already_pushed_count": total_already_pushed,
        "pages_fetched": pages_fetched,
        "target_limit": target_limit,
        "history_check_ok": history_check_ok,
    }


def download_candidates(character, candidates, session_id, out_dir):
    """下载已通过历史去重的作品，返回 (manifest 条目, 下载失败数)。"""
    saved = []
    failed_count = 0
    if len(candidates) == 0:
        return saved, failed_count

    os.makedirs(os.path.join(out_dir, character["id"]), exist_ok=True)
    for item in candidates:
        # 把候选图的名字和标签打出来，方便核对搜到的是不是这个角色
        print("  候选 #%s %s | 标签：%s" % (item.get("id"), item.get("title", "")[:24], " ".join(tag_names(item)[:6])))
        time.sleep(REQUEST_INTERVAL_SECONDS)
        base_url = original_base_url(item)
        if base_url == "":
            print("  下载失败 作品 %s：从缩略图地址推不出原图地址（%s）" % (item.get("id"), item.get("url", "")))
            failed_count += 1
            continue
        content = None
        extension = ""
        failure_note = ""
        try:
            content, extension, failure_note = download_original(base_url, build_headers(session_id))
        except Exception as error:
            print("  下载失败 作品 %s：%s" % (item.get("id"), error))
            failed_count += 1
            continue
        if content is None:
            print("  下载失败 作品 %s：%s（%s）" % (item.get("id"), failure_note, base_url))
            failed_count += 1
            continue
        file_name = str(item["id"]) + "." + extension
        file_path = os.path.join(out_dir, character["id"], file_name)
        try:
            with open(file_path, "wb") as file:
                file.write(content)
        except OSError as error:
            print("  保存失败 作品 %s：%s" % (item.get("id"), error))
            failed_count += 1
            continue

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
    return saved, failed_count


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
        character["fetch_limit"] = parse_fetch_limit(item.get("fetchLimit"))
        if character["id"] == "" or character["tag"] == "":
            print("  跳过不合格的角色记录：%s" % item)
            continue
        characters.append(character)

    print("从线上取到 %d 个启用角色" % len(characters))
    return characters


def load_unpushed_ids_from_api(url, pixiv_ids):
    """请求服务器批量查询历史记录，返回 (未推送编号集合, checked 数, pushed 数)。"""
    if url == "":
        raise RuntimeError("缺少环境变量 PUSHED_CHECK_URL")

    body = json.dumps({"pixivIds": pixiv_ids}).encode("utf-8")
    request = urllib.request.Request(
        url,
        data=body,
        headers={"Accept": "application/json", "Content-Type": "application/json"},
        method="POST",
    )
    try:
        with urllib.request.urlopen(request, timeout=PUSHED_CHECK_TIMEOUT_SECONDS) as response:
            response_body = response.read()
    except Exception as error:
        raise RuntimeError("历史记录接口请求失败：%s" % error) from error

    try:
        data = json.loads(response_body.decode("utf-8"))
    except Exception as error:
        raise RuntimeError("历史记录接口返回的不是 JSON：%s" % error) from error

    if not isinstance(data, dict) or data.get("code") != 200:
        raise RuntimeError("历史记录接口响应异常：%s" % str(data)[:400])
    result = data.get("data")
    if not isinstance(result, dict):
        raise RuntimeError("历史记录接口没有返回 data 对象")

    unpushed = result.get("unpushed")
    checked = result.get("checked")
    pushed = result.get("pushed")
    if not isinstance(unpushed, list) or not isinstance(checked, int) or not isinstance(pushed, int):
        raise RuntimeError("历史记录接口返回字段格式不正确")

    unpushed_ids = set()
    for value in unpushed:
        pixiv_id = normalize_pixiv_id(value)
        if pixiv_id is None:
            raise RuntimeError("历史记录接口返回了无效的作品编号")
        unpushed_ids.add(pixiv_id)

    if checked != len(pixiv_ids) or pushed < 0 or checked - pushed != len(unpushed_ids):
        raise RuntimeError("历史记录接口计数与编号列表不一致")
    return unpushed_ids, checked, pushed


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--characters-url", default=os.environ.get("CHARACTERS_URL", ""),
                        help="线上启用角色清单接口；必须配置，不会读取本地角色文件")
    parser.add_argument("--pushed-check-url", default=os.environ.get("PUSHED_CHECK_URL", ""),
                        help="批量查询历史推送编号的接口")
    parser.add_argument("--out", default="out", help="输出目录")
    parser.add_argument("--max-pages", type=int, default=DEFAULT_MAX_PAGES,
                        help="每个角色最多向后翻几页，防止触发 429（默认 %d）" % DEFAULT_MAX_PAGES)
    parser.add_argument("--dry-run", action="store_true", help="只搜索不下载，用来验证登录和标签")
    args = parser.parse_args()

    max_pages = max(1, args.max_pages)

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

    selected_characters = characters

    manifest = []
    total_saved = 0
    total_download_failures = 0
    total_selected = 0
    total_already_pushed = 0
    failed_characters = []
    successful_searches = 0
    search_results = []
    # 搜索阶段按角色动态翻页并调用历史去重，记录作品归属避免同一张图落入多个角色。
    seen_ids = set()
    history_check_ok = True
    for character in selected_characters:
        print("搜索 %s（%s，目标 %d 张，最多翻 %d 页）…" %
              (character["name"], character["tag"], character["fetch_limit"], max_pages))
        try:
            result = search_character_candidates(
                character, session_id, seen_ids, args.pushed_check_url, max_pages)
        except Exception as error:
            print("  失败：%s" % error)
            failed_characters.append(character["name"])
            continue
        if not result["history_check_ok"]:
            history_check_ok = False
        search_results.append(result)
        successful_searches += 1
        time.sleep(REQUEST_INTERVAL_SECONDS)

    for result in search_results:
        character = result["character"]
        new_candidates = result["items"]
        already_pushed_count = result["already_pushed_count"]

        total_already_pushed += already_pushed_count
        total_selected += len(new_candidates)
        print("角色 %s：共翻 %d 页，返回 %d 条，合格 %d 张，已推过 %d 张，本次取用 %d/%d 张" %
              (character["name"], result["pages_fetched"], result["result_count"],
               result["acceptable_count"], already_pushed_count,
               len(new_candidates), result["target_limit"]))

        if args.dry_run:
            continue
        if len(new_candidates) == 0:
            continue

        try:
            saved, failed_count = download_candidates(
                character, new_candidates, session_id, args.out)
        except Exception as error:
            print("  保存角色图片失败：%s" % error)
            total_download_failures += len(new_candidates)
            continue
        manifest.extend(saved)
        total_saved += len(saved)
        total_download_failures += failed_count

    print("")
    print("==== 汇总 ====")
    print("角色数 %d，搜索成功 %d 个，搜索失败 %d 个" %
          (len(selected_characters), successful_searches, len(failed_characters)))
    print("已推过 %d 张，本次取用 %d 张，保存图片 %d 张，下载失败 %d 张" %
          (total_already_pushed, total_selected, total_saved, total_download_failures))
    for name in failed_characters:
        print("  失败：" + name)

    if args.dry_run:
        if not history_check_ok:
            print("试跑未能查询历史记录，返回失败以便发现接口问题")
            return 1
        if len(failed_characters) > 0:
            print("试跑存在搜索失败角色，请检查日志")
            return 1
        print("试跑完成，没有下载或生成文件")
        return 0
    if successful_searches == 0:
        print("所有角色搜索都失败，本次不打包")
        return 1
    if total_selected == 0:
        if len(failed_characters) > 0:
            print("没有新图可打包，且有角色搜索失败，本次返回失败")
            return 1
        if not history_check_ok:
            print("历史查询失败且没有作品可下载，无法确认本次结果，本次返回失败")
            return 1
        print("本次没有新图，不产出图包")
        return 0
    if total_saved == 0:
        print("找到新图但没有成功下载，不打包，让任务以失败告终")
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
