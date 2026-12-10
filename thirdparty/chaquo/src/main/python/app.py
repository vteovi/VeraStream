import json

from importlib.machinery import SourceFileLoader


def spider(key, api):
    """把本地 .py 源实例化成爬虫。

    key 是源的唯一标识，同时用作模块名（文件名带中文或特殊字符时不能当模块名）；
    api 是宿主已经下载到本地的 .py 文件路径。
    """
    return SourceFileLoader(key, api).load_module().Spider()


def str2json(content):
    return json.loads(content)


def init(ru, extend):
    ru.init(extend)


def homeContent(ru, filter):
    return json.dumps(ru.homeContent(filter), ensure_ascii=False)


def homeVideoContent(ru):
    return json.dumps(ru.homeVideoContent(), ensure_ascii=False)


def categoryContent(ru, tid, pg, filter, extend):
    return json.dumps(ru.categoryContent(tid, pg, filter, str2json(extend)), ensure_ascii=False)


def detailContent(ru, array):
    return json.dumps(ru.detailContent(str2json(array)), ensure_ascii=False)


def playerContent(ru, flag, id, vipFlags):
    return json.dumps(ru.playerContent(flag, id, str2json(vipFlags)), ensure_ascii=False)


def searchContent(ru, key, quick):
    return json.dumps(ru.searchContent(key, quick), ensure_ascii=False)


def searchContentPage(ru, key, quick, pg):
    return json.dumps(ru.searchContentPage(key, quick, pg), ensure_ascii=False)


def manualVideoCheck(ru):
    return ru.manualVideoCheck()


def isVideoFormat(ru, url):
    return ru.isVideoFormat(url)
