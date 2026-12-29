package main

import (
	"bytes"
	"os"
	"testing"
)

// Runs in a temporary folder only, without installing or touching either service.
func TestCoachWindowsProtectionAndFamilyBinding(t *testing.T) {
	p := paths{data: t.TempDir()}
	r := route{Host: stubHost, Family: secret(), Epoch: secret()}
	if p.coachState(r) != "off" {
		t.Fatal("fresh install must be off")
	}
	key := mustPretendKey()
	if e := p.writeCoach(r, key); e != nil {
		t.Fatal(e)
	}
	b, e := os.ReadFile(p.coachFile())
	if e != nil || bytes.Contains(b, []byte(key)) {
		t.Fatal("expected protected data")
	}
	if saved, e := p.readCoach(r); e != nil || saved != key {
		t.Fatal("round trip failed")
	}
	changed := r
	changed.Family = secret()
	if p.coachState(changed) != "invalid" {
		t.Fatal("wrong family accepted")
	}
	changed = r
	changed.Epoch = secret()
	if p.coachState(changed) != "invalid" {
		t.Fatal("wrong epoch accepted")
	}
	changed = r
	changed.Host = "different.example.ts.net"
	if p.coachState(changed) != "invalid" {
		t.Fatal("wrong host accepted")
	}
	if p.writeCoach(r, "bad") == nil || p.coachState(r) != "on" {
		t.Fatal("invalid replacement overwrote existing key")
	}
	if e := os.WriteFile(p.coachFile(), []byte("broken"), 0600); e != nil {
		t.Fatal(e)
	}
	if p.coachState(r) != "invalid" {
		t.Fatal("invalid file accepted")
	}
	if _, err := os.Stat(p.file()); !os.IsNotExist(err) {
		t.Fatal("sync state was touched")
	}
}
