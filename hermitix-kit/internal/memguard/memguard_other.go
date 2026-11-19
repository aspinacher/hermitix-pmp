//go:build !windows && !linux

package memguard

import "errors"

func freeMemMB() (uint64, error) {
	return 0, errors.New("当前平台暂不支持内存探测(仅 Windows/Linux);可加 --force 放行")
}
