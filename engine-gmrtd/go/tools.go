//go:build tools

// Package tools keeps the packages gomobile needs to build the bindings in
// go.mod: gomobile bind refuses a module that does not require them.
package tools

import _ "golang.org/x/mobile/bind"
