// Adapted from LX-N Music src/utils/musicSdk (Apache-2.0). See THIRD_PARTY_NOTICES.md.
const getBatchMusicQualityInfo = (hashList) => {
  const resources = hashList.map((hash) => ({
    id: 0,
    type: 'audio',
    hash,
  }))

  const requestObj = httpFetch(
    `https://gateway.kugou.com/goodsmstore/v1/get_res_privilege?appid=1005&clientver=20049&clienttime=${Date.now()}&mid=NeZha`,
    {
      method: 'post',
      timeout: 15000,

      body: {
        behavior: 'play',
        clientver: '20049',
        resource: resources,
        area_code: '1',
        quality: '128',
        qualities: [
          '128',
          '320',
          'flac',
          'high',
          'dolby',
          'viper_atmos',
          'viper_tape',
          'viper_clear',
        ],
      },

      family: 4,
    }
  )

  const qualityInfoMap = {}

  requestObj.promise = requestObj.promise.then(({ statusCode, body }) => {
    if (statusCode != 200 || body.error_code != 0)
      return Promise.reject(new Error('获取音质信息失败'))

    body.data.forEach((songData, index) => {
      const hash = hashList[index]
      const types = []
      const _types = {}

      if (!songData || !songData.relate_goods) return

      for (const quality_data of songData.relate_goods) {
        if (quality_data.quality === '128') {
          let size = sizeFormate(quality_data.info.filesize)
          types.push({ type: '128k', size, hash: quality_data.hash })
          _types['128k'] = {
            size,
            hash: quality_data.hash,
          }
        }
        if (quality_data.quality === '320') {
          let size = sizeFormate(quality_data.info.filesize)
          types.push({ type: '320k', size, hash: quality_data.hash })
          _types['320k'] = {
            size,
            hash: quality_data.hash,
          }
        }
        if (quality_data.quality === 'flac') {
          let size = sizeFormate(quality_data.info.filesize)
          types.push({ type: 'flac', size, hash: quality_data.hash })
          _types.flac = {
            size,
            hash: quality_data.hash,
          }
        }
        if (quality_data.quality === 'high') {
          let size = sizeFormate(quality_data.info.filesize)
          types.push({ type: 'hires', size, hash: quality_data.hash })
          _types.hires = {
            size,
            hash: quality_data.hash,
          }
        }
        if (quality_data.quality === 'viper_clear') {
          let size = sizeFormate(quality_data.info.filesize)
          types.push({ type: 'master', size, hash: quality_data.hash })
          _types.master = {
            size,
            hash: quality_data.hash,
          }
        }
        if (quality_data.quality === 'viper_atmos') {
          let size = sizeFormate(quality_data.info.filesize)
          types.push({ type: 'atmos', size, hash: quality_data.hash })
          _types.atmos = {
            size,
            hash: quality_data.hash,
          }
        }
      }

      qualityInfoMap[hash] = { types, _types }
    })

    return qualityInfoMap
  })

  return requestObj
}

const catalog = {
  limit: 30,
  total: 0,
  page: 0,
  allPage: 1,
  musicSearch(str, page, limit) {
    const searchRequest = httpFetch(
      `https://songsearch.kugou.com/song_search_v2?keyword=${encodeURIComponent(
        str
      )}&page=${page}&pagesize=${limit}&userid=0&clientver=&platform=WebFilter&filter=2&iscorrection=1&privilege_filter=0&area_code=1`
    )
    return searchRequest.promise.then(({ body }) => body)
  },
  async handleResult(rawData) {
    let ids = new Set()
    const items = []

    rawData.forEach((item) => {
      const key = item.Audioid + item.FileHash
      if (!ids.has(key)) {
        ids.add(key)
        items.push(item)
      }

      for (const childItem of item.Grp || []) {
        const childKey = childItem.Audioid + childItem.FileHash
        if (!ids.has(childKey)) {
          ids.add(childKey)
          items.push(childItem)
        }
      }
    })

    const hashList = items.map((item) => item.FileHash)

    let qualityInfoMap = {}
    try {
      const qualityInfoRequest = getBatchMusicQualityInfo(hashList)
      qualityInfoMap = await qualityInfoRequest.promise
    } catch (error) {
      console.error('Failed to fetch quality info:', error)
    }

    return items.map((item) => {
      const { types = [], _types = {} } = qualityInfoMap[item.FileHash] || {}

      return {
        singer: decodeName(formatSingerName(item.Singers, 'name')),
        name: decodeName(item.SongName),
        albumName: decodeName(item.AlbumName),
        albumId: item.AlbumID,
        year: item.PublishTime?.toString().slice(0, 4),
        songmid: item.Audioid,
        source: 'kg',
        interval: formatPlayTime(item.Duration),
        _interval: item.Duration,
        img: item.Image ? item.Image.replace('{size}', '480') : null,
        lrc: null,
        otherSource: null,
        hash: item.FileHash,
        types,
        _types,
        typeUrl: {},
      }
    })
  },
  search(str, page = 1, limit, retryNum = 0) {
    if (++retryNum > 3) return Promise.reject(new Error('try max num'))
    if (limit == null) limit = this.limit

    return this.musicSearch(str, page, limit).then(async (result) => {
      if (!result || result.error_code !== 0) return this.search(str, page, limit, retryNum)

      let list = await this.handleResult(result.data.lists)

      if (list == null) return this.search(str, page, limit, retryNum)

      this.total = result.data.total
      this.page = page
      this.allPage = Math.ceil(this.total / limit)

      return Promise.resolve({
        list,
        allPage: this.allPage,
        limit,
        total: this.total,
        source: 'kg',
      })
    })
  },
}
