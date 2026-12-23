// Adapted from LX-N Music src/utils/musicSdk/index.js (Apache-2.0). See THIRD_PARTY_NOTICES.md.
// The host provides only built-in search adapters supported by the active script.
const findMusic = async (musicInfo) => {
  const { name, singer, albumName, interval } = musicInfo

  const query = `${name.trim()} ${singer || ''}`.trim()
  const lists = (await Promise.all(catalogs.map(async catalog => {
    try {
      return await Promise.race([
        catalog.search(query, 1, 25),
        new Promise(resolve => setTimeout(() => resolve(null), 5000)),
      ])
    } catch (_) { return null }
  }))).filter(result => Array.isArray(result?.list))

  const singersRxp = /、|&|;|；|\/|,|，|\|/
  const sortSingle = (singer) =>
    singersRxp.test(singer)
      ? singer
          .split(singersRxp)
          .sort((a, b) => a.localeCompare(b))
          .join('、')
      : singer || ''
  const sortMusic = (arr, callback) => {
    const tempResult = []
    for (let i = arr.length - 1; i > -1; i--) {
      const item = arr[i]
      if (callback(item)) {
        delete item.fSinger
        delete item.fMusicName
        delete item.fAlbumName
        delete item.fInterval
        tempResult.push(item)
        arr.splice(i, 1)
      }
    }
    tempResult.reverse()
    return tempResult
  }
  const getIntv = (interval) => {
    if (!interval || interval === '--/--') return 0
    let intvArr = String(interval).split(':')
    let intv = 0
    let unit = 1
    while (intvArr.length) {
      intv += parseInt(intvArr.pop()) * unit
      unit *= 60
    }
    return intv
  }
  const trimStr = (str) => (typeof str == 'string' ? str.trim() : str || '')
  const filterStr = (str) =>
    typeof str == 'string'
      ? str.replace(/\s|'|\.|,|，|&|"|、|\(|\)|（|）|`|~|-|<|>|\||\/|\]|\[|!|！/g, '')
      : String(str || '')
  const fMusicName = filterStr(name).toLowerCase()
  const fSinger = filterStr(sortSingle(singer)).toLowerCase()
  const fAlbumName = filterStr(albumName).toLowerCase()
  const fInterval = getIntv(interval)
  const isEqualsInterval = (intv) => Math.abs((fInterval || intv) - (intv || fInterval)) < 5
  // Pixelx keeps the original title and artist in the queue and on disk. Require
  // both to match and keep LX-N's duration tolerance and platform ranking.
  const result = lists.map(({ list }) => list.find(item => {
    item.fSinger = filterStr(sortSingle(trimStr(item.singer))).toLowerCase()
    item.fMusicName = filterStr(item.name).toLowerCase()
    item.fAlbumName = filterStr(item.albumName).toLowerCase()
    item.fInterval = getIntv(item.interval)
    return item.fSinger && item.fSinger === fSinger && item.fMusicName === fMusicName &&
      isEqualsInterval(item.fInterval)
  })).filter(Boolean)
  const newResult = []
  if (result.length) {
    newResult.push(
      ...sortMusic(
        result,
        (item) =>
          item.fSinger == fSinger && item.fMusicName == fMusicName && item.interval == interval
      )
    )
    newResult.push(
      ...sortMusic(
        result,
        (item) =>
          item.fMusicName == fMusicName && item.fSinger == fSinger && item.fAlbumName == fAlbumName
      )
    )
    newResult.push(
      ...sortMusic(result, (item) => item.fSinger == fSinger && item.fMusicName == fMusicName)
    )
  }
  return newResult
}

lx.on(lx.EVENT_NAMES.request, async ({ info }) => ({ list: await findMusic(info), allPage: 1 }))
lx.send(lx.EVENT_NAMES.inited, { sources: {} })
