// devkit - repo dev helper (emergency channel).
// See usage in main(); contents are read from files, not argv,
// so surgical edits survive an unreliable tool-call layer.
package main

import (
	"fmt"
	"os"
	"path/filepath"
	"regexp"
	"strings"
)

func main() {
	if len(os.Args) < 2 {
		usage()
	}
	args := os.Args[2:]
	switch os.Args[1] {
	case "grep":
		if len(args) < 2 {
			usage()
		}
		grep(args[0], args[1])
	case "replace":
		need(args, 3)
		replace(args[0], args[1], args[2])
	case "insert-before":
		need(args, 3)
		insert(args[0], args[1], args[2], true)
	case "insert-after":
		need(args, 3)
		insert(args[0], args[1], args[2], false)
	case "append":
		need(args, 2)
		appendFile(args[0], args[1])
	default:
		usage()
	}
}

func usage() {
	fmt.Println("usage: devkit grep|replace|insert-before|insert-after|append ...")
	os.Exit(2)
}

func need(args []string, n int) {
	if len(args) < n {
		usage()
	}
}

func read(path string) string {
	data, err := os.ReadFile(path)
	if err != nil {
		fmt.Printf("!!! read %s: %v\n", path, err)
		os.Exit(1)
	}
	return string(data)
}

func write(path, content string) {
	if err := os.WriteFile(path, []byte(content), 0o644); err != nil {
		fmt.Printf("!!! write %s: %v\n", path, err)
		os.Exit(1)
	}
}

func grep(pattern, glob string) {
	re, err := regexp.Compile(pattern)
	if err != nil {
		fmt.Printf("!!! regex: %v\n", err)
		os.Exit(1)
	}
	files, _ := filepath.Glob(glob)
	if files == nil {
		fmt.Println("(no files)")
		return
	}
	for _, f := range files {
		data, err := os.ReadFile(f)
		if err != nil {
			continue
		}
		for i, line := range strings.Split(string(data), "\n") {
			if re.MatchString(line) {
				fmt.Printf("%s:%d: %s\n", filepath.Base(f), i+1, strings.TrimRight(line, "\r"))
			}
		}
	}
}

func replace(file, oldFile, newFile string) {
	t := read(file)
	oldS, newS := read(oldFile), read(newFile)
	if !strings.Contains(t, oldS) {
		fmt.Println("NOT FOUND")
		os.Exit(1)
	}
	write(file, strings.Replace(t, oldS, newS, 1))
	fmt.Println("OK")
}

func insert(file, markerFile, contentFile string, before bool) {
	t := read(file)
	marker, content := read(markerFile), read(contentFile)
	if !strings.Contains(t, marker) {
		fmt.Println("NOT FOUND")
		os.Exit(1)
	}
	if before {
		write(file, strings.Replace(t, marker, content+marker, 1))
	} else {
		write(file, strings.Replace(t, marker, marker+content, 1))
	}
	fmt.Println("OK")
}

func appendFile(file, contentFile string) {
	f, err := os.OpenFile(file, os.O_APPEND|os.O_CREATE|os.O_WRONLY, 0o644)
	if err != nil {
		fmt.Printf("!!! open %s: %v\n", file, err)
		os.Exit(1)
	}
	defer f.Close()
	f.WriteString(read(contentFile))
	fmt.Println("OK")
}
