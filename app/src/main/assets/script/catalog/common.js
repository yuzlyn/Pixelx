// Adapted from LX-N Music src/utils/musicSdk (Apache-2.0). See THIRD_PARTY_NOTICES.md.
const sizeFormate = (size) => {
  // https://gist.github.com/thomseddon/3511330
  if (!size) return '0 B'
  let units = ['B', 'KB', 'MB', 'GB', 'TB']
  let number = Math.floor(Math.log(size) / Math.log(1024))
  return `${(size / Math.pow(1024, Math.floor(number))).toFixed(2)} ${units[number]}`
}

const numFix = (n) => (n < 10 ? `0${n}` : n.toString())
const formatPlayTime = (time) => {
  let m = Math.trunc(time / 60)
  let s = Math.trunc(time % 60)
  return m == 0 && s == 0 ? '--/--' : numFix(m) + ':' + numFix(s)
}

const formatSingerName = (singers, nameKey = 'name', join = '、') => {
  if (Array.isArray(singers)) {
    const singer = []
    singers.forEach((item) => {
      let name = item[nameKey]
      if (!name) return
      singer.push(name)
    })
    return decodeName(singer.join(join))
  }
  return decodeName(String(singers ?? ''))
}

const toMD5 = lx.utils.crypto.md5
const formatSinger = rawData => rawData.replace(/&/g, '、')
const httpFetch = (url, options = {}) => ({
  promise: new Promise((resolve, reject) => {
    lx.request(url, options, (err, resp) => {
      if (err) reject(err)
      else if (resp.statusCode < 200 || resp.statusCode >= 300) reject(new Error(`HTTP ${resp.statusCode}`))
      else resolve(resp)
    })
  }),
})
