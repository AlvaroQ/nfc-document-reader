module github.com/alvaroq/nfc-document-reader/engine-gmrtd/go

go 1.27.3

require (
	github.com/gmrtd/gmrtd v1.10.0
	golang.org/x/mobile v0.0.0-20260811152309-903fc839b21d
)

require (
	github.com/aead/cmac v0.0.0-20160719120800-7af84192f0b1 // indirect
	github.com/fxamacker/cbor/v2 v2.10.0 // indirect
	github.com/x448/float16 v0.8.4 // indirect
	golang.org/x/mod v0.40.0 // indirect
	golang.org/x/sync v0.22.0 // indirect
	golang.org/x/tools v0.49.0 // indirect
	github.com/alvaroq/nfc-document-reader/engine-gmrtd/go/third_party/brainpool v0.0.0 // indirect
)

replace github.com/gmrtd/gmrtd => ./third_party/gmrtd

replace github.com/alvaroq/nfc-document-reader/engine-gmrtd/go/third_party/brainpool => ./third_party/brainpool
