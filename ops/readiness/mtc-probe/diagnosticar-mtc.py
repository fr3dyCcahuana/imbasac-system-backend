#!/usr/bin/env python3
"""Standalone MTC diagnostic launcher. Does not restart or change the ERP."""
import os
import pathlib
import pwd
import subprocess
import sys
import tempfile

SERVICE = "pos-backend.service"
BROWSER_ENV = frozenset({
    "HOME", "LANG", "LC_ALL", "TMPDIR",
    "PLAYWRIGHT_BROWSERS_PATH", "PLAYWRIGHT_NODEJS_PATH", "PLAYWRIGHT_DRIVER_TMPDIR",
})

def browser_environment(raw, fallback_home):
    original = {}
    for entry in raw.split(b"\0"):
        key, separator, value = entry.partition(b"=")
        if separator:
            name = key.decode("utf-8", errors="replace")
            if name in BROWSER_ENV:
                original[name] = value.decode("utf-8", errors="surrogateescape")
    original.setdefault("HOME", fallback_home)
    original.setdefault("LANG", "C.UTF-8")
    original["PATH"] = "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"
    original["PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD"] = "1"
    return original

def java_command(args, working_directory, java, probe):
    try:
        jar = pathlib.Path(args[args.index("-jar") + 1])
    except (ValueError, IndexError):
        raise ValueError("El servicio no utiliza el formato Java -jar esperado.")
    if not jar.is_absolute():
        jar = pathlib.Path(working_directory) / jar
    return [str(java), "-Dfile.encoding=UTF-8", "-Dloader.main=ImbasacMtcProbe",
            "-Dloader.path=" + str(probe), "-cp", str(jar.resolve()),
            "org.springframework.boot.loader.launch.PropertiesLauncher"]

def main():
    if os.geteuid() != 0:
        raise ValueError("Ejecuta este diagnostico como root para identificar el usuario del servicio.")
    probe = pathlib.Path(__file__).resolve().with_name("mtc-probe.jar")
    if not probe.is_file():
        raise ValueError("Coloca mtc-probe.jar junto a diagnosticar-mtc.py.")
    result = subprocess.run(["systemctl", "show", SERVICE, "-p", "MainPID", "--value"],
                            check=True, capture_output=True, text=True)
    pid = int(result.stdout.strip())
    if pid <= 0:
        raise ValueError("El backend no esta activo. No se inicio ni reinicio ningun servicio.")
    proc = pathlib.Path("/proc") / str(pid)
    status = {}
    for line in (proc / "status").read_text().splitlines():
        key, separator, values = line.partition(":")
        if separator and key in ("Uid", "Gid", "Groups"):
            status[key] = [int(value) for value in values.split()]
    uid = status["Uid"][1]
    gid = status["Gid"][1]
    user = pwd.getpwuid(uid)
    environment = browser_environment((proc / "environ").read_bytes(), user.pw_dir)
    args = [value.decode("utf-8", errors="surrogateescape")
            for value in (proc / "cmdline").read_bytes().split(b"\0") if value]
    cwd = (proc / "cwd").resolve()
    command = java_command(args, cwd, (proc / "exe").resolve(), probe)
    captures = pathlib.Path(tempfile.mkdtemp(prefix="imbasac-mtc-probe-"))
    os.chown(captures, uid, gid)
    command.insert(1, "-Dmtc.probe.output-dir=" + str(captures))
    print("DIAGNOSTICO_MTC servicio=" + SERVICE + " usuario=" + user.pw_name, flush=True)
    print("Solo abre un desafio de prueba; no responde captcha ni consulta licencias.", flush=True)
    print("No inicia Spring, no usa la base de datos y no descarga navegadores.", flush=True)
    print("CAPTURAS_DEL_CUADRO=" + str(captures), flush=True)
    print("Conserva la misma sesion hasta 40 segundos adicionales, sin responder ni consultar.", flush=True)
    result = subprocess.run(command, cwd=cwd, env=environment, user=uid, group=gid,
                            extra_groups=status.get("Groups", []), timeout=120, umask=0o077)
    return result.returncode

if __name__ == "__main__":
    try:
        sys.exit(main())
    except ValueError as error:
        print("ERROR: " + str(error), file=sys.stderr)
        sys.exit(2)
    except subprocess.TimeoutExpired:
        print("ERROR: el diagnostico excedio 120 segundos. El ERP sigue funcionando.", file=sys.stderr)
        sys.exit(3)
    except (OSError, subprocess.CalledProcessError) as error:
        print("ERROR de ejecucion: " + type(error).__name__ + ". No se modifico el servicio.", file=sys.stderr)
        sys.exit(4)
