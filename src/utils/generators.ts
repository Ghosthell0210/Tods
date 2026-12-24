import {DeployConfig, GeneratedArtifact} from '../types/deploy';
import {
  resolveEnvFilePath,
  resolveInstallDir,
  resolveServiceFilePath,
  resolveVenvPath,
} from './validation';

function shQuote(value: string): string {
  return `'${value.replace(/'/g, `'\\''`)}'`;
}

function systemdQuote(value: string): string {
  if (!/[\s"'\\]/.test(value)) {
    return value;
  }
  return `"${value.replace(/\\/g, '\\\\').replace(/"/g, '\\"')}"`;
}

export function generateEnvFile(config: DeployConfig): string {
  const num = config.serverNumber.trim() || '53XXXXXXXX';
  return [
    `# Archivo de entorno para ${config.serviceName}.service`,
    `# Permisos recomendados: sudo chmod 600 ${resolveEnvFilePath(config)}`,
    `# No subas este archivo a GitHub ni lo compartas en logs.`,
    ``,
    `RTCVPN_SERVER_NUMBER=${num}`,
    ``,
  ].join('\n');
}

export function generateSystemdService(config: DeployConfig): string {
  const installDir = resolveInstallDir(config);
  const venvPath = resolveVenvPath(config);
  const envFile = resolveEnvFilePath(config);
  const unbuffered = config.enableUnbufferedPython ? '-u ' : '';
  const pythonExec = `${venvPath}/bin/python`;
  const scriptExec = `${installDir}/${config.entryScript.trim() || 'rtcvpn_server.py'}`;
  const serverArg = config.useEnvironmentFile
    ? '${RTCVPN_SERVER_NUMBER}'
    : config.serverNumber.trim() || '53XXXXXXXX';

  const serviceLines: string[] = [
    '[Unit]',
    `Description=${config.serviceDescription.trim() || 'rtcvpn-server para toDus VPN'}`,
    'After=network-online.target',
    'Wants=network-online.target',
    '',
    '[Service]',
    'Type=simple',
    `User=${config.linuxUser.trim() || 'ubuntu'}`,
    `WorkingDirectory=${installDir}`,
  ];

  if (config.useEnvironmentFile) {
    serviceLines.push(`EnvironmentFile=${envFile}`);
  }

  serviceLines.push(
    `ExecStart=${systemdQuote(pythonExec)} ${unbuffered}${systemdQuote(scriptExec)} ${serverArg}`,
    `Restart=${config.restartPolicy}`,
    `RestartSec=${Math.max(1, Math.round(config.restartSec))}`,
  );

  if (config.enableHardening) {
    serviceLines.push(
      '',
      '# Directivas de seguridad recomendadas',
      'NoNewPrivileges=true',
      'PrivateTmp=true',
      'ProtectSystem=full',
      'ProtectKernelTunables=true',
      'ProtectKernelModules=true',
      'ProtectControlGroups=true',
    );
  }

  serviceLines.push('', '[Install]', 'WantedBy=multi-user.target', '');
  return serviceLines.join('\n');
}

export function generateSystemdCommands(config: DeployConfig) {
  const service = config.serviceName.trim() || 'rtcvpn';
  const servicePath = resolveServiceFilePath(config);
  const envPath = resolveEnvFilePath(config);
  const envDir = `/etc/${service}`;

  const installUnit = config.useEnvironmentFile
    ? [
        `sudo mkdir -p ${shQuote(envDir)}`,
        `sudo cp ${service}.env ${shQuote(envPath)}`,
        `sudo chown root:${shQuote(config.linuxUser.trim() || 'ubuntu')} ${shQuote(envPath)}`,
        `sudo chmod 640 ${shQuote(envPath)}`,
        `sudo cp ${service}.service ${shQuote(servicePath)}`,
        'sudo systemctl daemon-reload',
        `sudo systemctl enable --now ${shQuote(service)}`,
      ].join('\n')
    : [
        `sudo cp ${service}.service ${shQuote(servicePath)}`,
        'sudo systemctl daemon-reload',
        `sudo systemctl enable --now ${shQuote(service)}`,
      ].join('\n');

  return {
    installUnit,
    status: `sudo systemctl status ${shQuote(service)}`,
    logsLive: `sudo journalctl -u ${shQuote(service)} -f`,
    logsRecent: `sudo journalctl -u ${shQuote(service)} -n 100 --no-pager`,
    logsFilterXmpp: `sudo journalctl -u ${shQuote(service)} -f | grep -E "\\[xmpp\\]|CALL|OFFER|\\[open\\]"`,
    restart: `sudo systemctl restart ${shQuote(service)}`,
    stop: `sudo systemctl stop ${shQuote(service)}`,
    disable: `sudo systemctl disable --now ${shQuote(service)}`,
    editEnv: `sudo nano ${shQuote(envPath)} && sudo systemctl restart ${shQuote(service)}`,
  };
}

export function generateInstallScript(config: DeployConfig): string {
  const user = config.linuxUser.trim() || 'ubuntu';
  const service = config.serviceName.trim() || 'rtcvpn';
  const installDir = resolveInstallDir(config);
  const venvPath = resolveVenvPath(config);
  const servicePath = resolveServiceFilePath(config);
  const envPath = resolveEnvFilePath(config);
  const envDir = `/etc/${service}`;
  const repoUrl = `https://github.com/${config.githubUser.trim() || 'TU_USUARIO'}/${config.githubRepo.trim() || 'rtcvpn-server'}.git`;
  const branch = config.githubBranch.trim() || 'main';
  const minMajorMinor = config.pythonMinVersion;
  const minMinor = minMajorMinor.split('.')[1];
  const scriptFile = config.entryScript.trim() || 'rtcvpn_server.py';
  const defaultNum = config.serverNumber.trim() || '53XXXXXXXX';
  const isInteractive = config.interactiveInstaller;

  const unbufferedFlag = config.enableUnbufferedPython ? '-u ' : '';
  const hardeningBlock = config.enableHardening
    ? [
        '',
        '# Directivas de seguridad recomendadas',
        'NoNewPrivileges=true',
        'PrivateTmp=true',
        'ProtectSystem=full',
        'ProtectKernelTunables=true',
        'ProtectKernelModules=true',
        'ProtectControlGroups=true',
      ]
    : [];

  if (!isInteractive) {
    const serviceContent = generateSystemdService(config);
    const envContent = generateEnvFile(config);
    const lines: string[] = [
      '#!/usr/bin/env bash',
      'set -euo pipefail',
      '',
      `# Instalador automático para ${service} (${config.distro === 'ubuntu' ? 'Ubuntu' : 'Debian'})`,
      '# Ejecuta con: bash install.sh',
      '',
      `SERVICE_NAME=${shQuote(service)}`,
      `TARGET_USER=${shQuote(user)}`,
      `INSTALL_DIR=${shQuote(installDir)}`,
      `VENV_DIR=${shQuote(venvPath)}`,
      `SERVICE_FILE=${shQuote(servicePath)}`,
      `ENTRY_SCRIPT=${shQuote(scriptFile)}`,
      `REPO_URL=${shQuote(repoUrl)}`,
      `REPO_BRANCH=${shQuote(branch)}`,
      `ENV_DIR=${shQuote(envDir)}`,
      `ENV_FILE=${shQuote(envPath)}`,
      '',
      'if [[ "${EUID}" -eq 0 ]]; then',
      '  SUDO=""',
      'else',
      '  SUDO="sudo"',
      'fi',
      '',
      'echo "[1/6] Actualizando índices e instalando paquetes base..."',
      '${SUDO} apt-get update -y',
      '${SUDO} apt-get install -y python3 python3-venv python3-pip git curl',
      '',
      `echo "[2/6] Verificando versión de Python (>= ${minMajorMinor})..."`,
      `python3 -c "import sys; sys.exit(0 if sys.version_info >= (3, ${minMinor}) else 1)" || {`,
      `  echo "ERROR: Se requiere Python ${minMajorMinor} o superior." >&2`,
      '  python3 --version >&2',
      '  exit 1',
      '}',
      'python3 --version',
      '',
      'if ! id "${TARGET_USER}" >/dev/null 2>&1; then',
      '  echo "ERROR: El usuario Linux ${TARGET_USER} no existe en este VPS." >&2',
      '  exit 1',
      'fi',
      '',
      'echo "[3/6] Verificando código fuente en ${INSTALL_DIR}..."',
    ];

    if (config.uploadMethod === 'git') {
      lines.push(
        'if [[ ! -d "${INSTALL_DIR}" ]]; then',
        '  ${SUDO} mkdir -p "$(dirname "${INSTALL_DIR}")"',
        '  ${SUDO} chown "${TARGET_USER}:${TARGET_USER}" "$(dirname "${INSTALL_DIR}")"',
        '  ${SUDO} -u "${TARGET_USER}" git clone --branch "${REPO_BRANCH}" "${REPO_URL}" "${INSTALL_DIR}"',
        'else',
        '  echo "La carpeta ya existe; se conservan los archivos locales."',
        'fi',
      );
    } else {
      lines.push(
        'if [[ ! -f "${INSTALL_DIR}/${ENTRY_SCRIPT}" ]]; then',
        '  echo "ERROR: No se encontró ${INSTALL_DIR}/${ENTRY_SCRIPT}." >&2',
        '  echo "Sube primero los archivos por SCP antes de ejecutar este instalador." >&2',
        '  exit 1',
        'fi',
      );
    }

    lines.push(
      '',
      'if [[ ! -f "${INSTALL_DIR}/requirements.txt" ]]; then',
      '  echo "ERROR: Falta ${INSTALL_DIR}/requirements.txt." >&2',
      '  exit 1',
      'fi',
      '',
      'echo "[4/6] Creando entorno virtual e instalando dependencias..."',
      '${SUDO} -u "${TARGET_USER}" python3 -m venv "${VENV_DIR}"',
      '${SUDO} -u "${TARGET_USER}" "${VENV_DIR}/bin/pip" install --upgrade pip',
      '${SUDO} -u "${TARGET_USER}" "${VENV_DIR}/bin/pip" install -r "${INSTALL_DIR}/requirements.txt"',
      '',
    );

    if (config.useEnvironmentFile) {
      lines.push(
        'echo "[5/6] Configurando archivo de entorno y unidad systemd..."',
        '${SUDO} mkdir -p "${ENV_DIR}"',
        'if [[ ! -f "${ENV_FILE}" ]]; then',
        '  ${SUDO} tee "${ENV_FILE}" >/dev/null <<\'EOF_ENV\'',
        ...envContent.trimEnd().split('\n'),
        'EOF_ENV',
        '  ${SUDO} chown "root:${TARGET_USER}" "${ENV_FILE}"',
        '  ${SUDO} chmod 640 "${ENV_FILE}"',
        '  echo "AVISO: Revisa y reemplaza el número real en ${ENV_FILE} si aún tiene un marcador."',
        'else',
        '  echo "Se conserva el archivo existente ${ENV_FILE}."',
        'fi',
        '',
      );
    } else {
      lines.push('echo "[5/6] Configurando unidad systemd..."');
    }

    lines.push(
      '${SUDO} tee "${SERVICE_FILE}" >/dev/null <<\'EOF_SERVICE\'',
      ...serviceContent.trimEnd().split('\n'),
      'EOF_SERVICE',
      '',
      '${SUDO} systemctl daemon-reload',
      '${SUDO} systemctl enable "${SERVICE_NAME}"',
      '',
      'echo "[6/6] Listo para iniciar."',
    );

    if (config.useEnvironmentFile) {
      lines.push(
        'if grep -qE "RTCVPN_SERVER_NUMBER=53[0-9]{8}$" "${ENV_FILE}"; then',
        '  ${SUDO} systemctl restart "${SERVICE_NAME}"',
        '  echo "Servicio ${SERVICE_NAME} iniciado. Revisa logs con:"',
        '  echo "  sudo journalctl -u ${SERVICE_NAME} -f"',
        'else',
        '  echo "Antes de arrancar, edita ${ENV_FILE} con tu número real (10 dígitos empezando por 53):"',
        '  echo "  sudo nano ${ENV_FILE}"',
        '  echo "  sudo systemctl start ${SERVICE_NAME}"',
        'fi',
      );
    } else {
      lines.push(
        'if grep -qE "53[0-9]{8}" "${SERVICE_FILE}"; then',
        '  ${SUDO} systemctl restart "${SERVICE_NAME}"',
        '  echo "Servicio ${SERVICE_NAME} iniciado. Revisa logs con:"',
        '  echo "  sudo journalctl -u ${SERVICE_NAME} -f"',
        'else',
        '  echo "Antes de arrancar, edita ${SERVICE_FILE} con tu número real (10 dígitos empezando por 53):"',
        '  echo "  sudo nano ${SERVICE_FILE}"',
        '  echo "  sudo systemctl daemon-reload && sudo systemctl start ${SERVICE_NAME}"',
        'fi',
      );
    }

    lines.push('');
    return lines.join('\n');
  }

  // Interactive mode with terminal prompts and -y flag support
  const lines: string[] = [
    '#!/usr/bin/env bash',
    'set -euo pipefail',
    '',
    `# Instalador interactivo para ${service} (${config.distro === 'ubuntu' ? 'Ubuntu' : 'Debian'})`,
    '# Uso interactivo: bash install.sh',
    '# Uso sin preguntas: bash install.sh -y',
    '',
    'ASSUME_YES=0',
    'if [[ "${1:-}" == "-y" || "${1:-}" == "--non-interactive" ]]; then',
    '  ASSUME_YES=1',
    'fi',
    '',
    `SERVICE_NAME=${shQuote(service)}`,
    `SERVICE_DESC=${shQuote(config.serviceDescription.trim() || 'rtcvpn-server para toDus VPN')}`,
    `TARGET_USER=${shQuote(user)}`,
    `INSTALL_DIR=${shQuote(installDir)}`,
    `VENV_NAME=${shQuote(config.venvDirName.trim() || '.venv')}`,
    `ENTRY_SCRIPT=${shQuote(scriptFile)}`,
    `REPO_URL=${shQuote(repoUrl)}`,
    `REPO_BRANCH=${shQuote(branch)}`,
    `SERVER_NUMBER=${shQuote(defaultNum)}`,
    `UPLOAD_METHOD=${shQuote(config.uploadMethod)}`,
    `USE_ENV_FILE=${config.useEnvironmentFile ? '1' : '0'}`,
    '',
    'if [[ "${EUID}" -eq 0 ]]; then',
    '  SUDO=""',
    'else',
    '  SUDO="sudo"',
    'fi',
    '',
    'ask_default() {',
    '  local prompt="$1" default="$2" reply=""',
    '  if [[ "${ASSUME_YES}" -eq 1 ]]; then',
    '    printf "%s" "${default}"',
    '    return',
    '  fi',
    '  read -r -p "${prompt} [${default}]: " reply',
    '  if [[ -z "${reply}" ]]; then',
    '    printf "%s" "${default}"',
    '  else',
    '    printf "%s" "${reply}"',
    '  fi',
    '}',
    '',
    'ask_yes_no() {',
    '  local prompt="$1" default_yes="${2:-1}" reply="" hint="S/n"',
    '  if [[ "${default_yes}" -eq 0 ]]; then hint="s/N"; fi',
    '  if [[ "${ASSUME_YES}" -eq 1 ]]; then',
    '    return $((default_yes == 1 ? 0 : 1))',
    '  fi',
    '  read -r -p "${prompt} (${hint}): " reply',
    '  if [[ -z "${reply}" ]]; then',
    '    return $((default_yes == 1 ? 0 : 1))',
    '  fi',
    '  [[ "${reply}" =~ ^[sSyY] ]]',
    '}',
    '',
    'echo "================================================"',
    'echo "  Asistente de instalación: ${SERVICE_NAME}"',
    'echo "================================================"',
    'echo "Pulsa Enter para aceptar el valor entre corchetes."',
    'echo ""',
    '',
    'SERVICE_NAME="$(ask_default "Nombre del servicio systemd" "${SERVICE_NAME}")"',
    'PREV_USER="${TARGET_USER}"',
    'TARGET_USER="$(ask_default "Usuario Linux que ejecutará el servicio" "${TARGET_USER}")"',
    'if ! id "${TARGET_USER}" >/dev/null 2>&1; then',
    '  echo "ERROR: El usuario Linux ${TARGET_USER} no existe en este VPS." >&2',
    '  exit 1',
    'fi',
    '',
    'if [[ "${TARGET_USER}" != "${PREV_USER}" ]]; then',
    '  if [[ "${TARGET_USER}" == "root" ]]; then',
    `    INSTALL_DIR="/root/$(basename "${'$'}{INSTALL_DIR}")"`,
    '  else',
    `    INSTALL_DIR="/home/${'$'}{TARGET_USER}/$(basename "${'$'}{INSTALL_DIR}")"`,
    '  fi',
    'fi',
    'INSTALL_DIR="$(ask_default "Carpeta del proyecto en el VPS" "${INSTALL_DIR}")"',
    'if [[ "${INSTALL_DIR}" != /* ]]; then',
    '  echo "ERROR: La ruta debe ser absoluta (empezar por /)." >&2',
    '  exit 1',
    'fi',
    '',
    'while true; do',
    '  SERVER_NUMBER="$(ask_default "Número de servidor (10 dígitos, inicia con 53)" "${SERVER_NUMBER}")"',
    '  if [[ "${SERVER_NUMBER}" =~ ^53[0-9]{8}$ ]]; then',
    '    break',
    '  fi',
    '  if [[ "${ASSUME_YES}" -eq 1 || "${SERVER_NUMBER}" =~ ^53[xX*]{4,8}$ ]]; then',
    '    echo "AVISO: Se guardará el marcador temporal ${SERVER_NUMBER}. Deberás editarlo antes de arrancar."',
    '    break',
    '  fi',
    '  echo "Formato inválido. Debe tener exactamente 10 dígitos y empezar con 53."',
    'done',
    '',
    'VENV_DIR="${INSTALL_DIR}/${VENV_NAME}"',
    'SERVICE_FILE="/etc/systemd/system/${SERVICE_NAME}.service"',
    'ENV_DIR="/etc/${SERVICE_NAME}"',
    'ENV_FILE="${ENV_DIR}/${SERVICE_NAME}.env"',
    '',
    'echo ""',
    'echo "Resumen de la instalación:"',
    'echo "  Servicio: ${SERVICE_NAME}.service"',
    'echo "  Usuario:  ${TARGET_USER}"',
    'echo "  Carpeta:  ${INSTALL_DIR}"',
    'echo "  Venv:     ${VENV_DIR}"',
    'if [[ "${USE_ENV_FILE}" -eq 1 ]]; then',
    '  echo "  EnvFile:  ${ENV_FILE}"',
    'fi',
    'echo ""',
    'if ! ask_yes_no "¿Continuar con la instalación?" 1; then',
    '  echo "Instalación cancelada por el usuario."',
    '  exit 0',
    'fi',
    '',
    'if [[ -f "./check_network.sh" ]] && ask_yes_no "¿Probar primero conectividad saliente y TURN (check_network.sh)?" 1; then',
    '  bash ./check_network.sh || {',
    '    if ! ask_yes_no "Falló alguna prueba de red. ¿Deseas continuar de todos modos?" 0; then',
    '      exit 1',
    '    fi',
    '  }',
    'fi',
    '',
    'echo ""',
    'echo "[1/6] Actualizando paquetes base..."',
    '${SUDO} apt-get update -y',
    '${SUDO} apt-get install -y python3 python3-venv python3-pip git curl',
    '',
    `echo "[2/6] Verificando versión de Python (>= ${minMajorMinor})..."`,
    `python3 -c "import sys; sys.exit(0 if sys.version_info >= (3, ${minMinor}) else 1)" || {`,
    `  echo "ERROR: Se requiere Python ${minMajorMinor} o superior." >&2`,
    '  python3 --version >&2',
    '  exit 1',
    '}',
    'python3 --version',
    '',
    'echo "[3/6] Verificando código fuente en ${INSTALL_DIR}..."',
    'if [[ ! -f "${INSTALL_DIR}/${ENTRY_SCRIPT}" ]]; then',
    '  if [[ "${UPLOAD_METHOD}" == "git" ]]; then',
    '    ${SUDO} mkdir -p "$(dirname "${INSTALL_DIR}")"',
    '    ${SUDO} chown "${TARGET_USER}:${TARGET_USER}" "$(dirname "${INSTALL_DIR}")"',
    '    ${SUDO} -u "${TARGET_USER}" git clone --branch "${REPO_BRANCH}" "${REPO_URL}" "${INSTALL_DIR}"',
    '  else',
    '    echo "ERROR: No se encontró ${INSTALL_DIR}/${ENTRY_SCRIPT}." >&2',
    '    echo "Sube primero los archivos por SCP antes de ejecutar este instalador." >&2',
    '    exit 1',
    '  fi',
    'else',
    '  echo "Código detectado en ${INSTALL_DIR}; se conservan los archivos locales."',
    'fi',
    '',
    'if [[ ! -f "${INSTALL_DIR}/requirements.txt" ]]; then',
    '  echo "ERROR: Falta ${INSTALL_DIR}/requirements.txt." >&2',
    '  exit 1',
    'fi',
    '',
    'echo "[4/6] Creando entorno virtual e instalando dependencias..."',
    '${SUDO} -u "${TARGET_USER}" python3 -m venv "${VENV_DIR}"',
    '${SUDO} -u "${TARGET_USER}" "${VENV_DIR}/bin/pip" install --upgrade pip',
    '${SUDO} -u "${TARGET_USER}" "${VENV_DIR}/bin/pip" install -r "${INSTALL_DIR}/requirements.txt"',
    '',
    'echo "[5/6] Generando unidad systemd..."',
    'if [[ "${USE_ENV_FILE}" -eq 1 ]]; then',
    '  ${SUDO} mkdir -p "${ENV_DIR}"',
    '  ${SUDO} tee "${ENV_FILE}" >/dev/null <<EOF_ENV',
    '# Archivo de entorno para ${SERVICE_NAME}.service',
    '# No subas este archivo a GitHub.',
    'RTCVPN_SERVER_NUMBER=${SERVER_NUMBER}',
    'EOF_ENV',
    '  ${SUDO} chown "root:${TARGET_USER}" "${ENV_FILE}"',
    '  ${SUDO} chmod 640 "${ENV_FILE}"',
    '  EXEC_ARG="\${RTCVPN_SERVER_NUMBER}"',
    '  ENV_LINE="EnvironmentFile=${ENV_FILE}"',
    'else',
    '  EXEC_ARG="${SERVER_NUMBER}"',
    '  ENV_LINE=""',
    'fi',
    '',
    '${SUDO} tee "${SERVICE_FILE}" >/dev/null <<EOF_SERVICE',
    '[Unit]',
    'Description=${SERVICE_DESC}',
    'After=network-online.target',
    'Wants=network-online.target',
    '',
    '[Service]',
    'Type=simple',
    'User=${TARGET_USER}',
    'WorkingDirectory=${INSTALL_DIR}',
    '${ENV_LINE}',
    `ExecStart=\${VENV_DIR}/bin/python ${unbufferedFlag}\${INSTALL_DIR}/\${ENTRY_SCRIPT} \${EXEC_ARG}`,
    `Restart=${config.restartPolicy}`,
    `RestartSec=${Math.max(1, Math.round(config.restartSec))}`,
    ...hardeningBlock,
    '',
    '[Install]',
    'WantedBy=multi-user.target',
    'EOF_SERVICE',
    '',
    '# Quitar línea vacía accidental si no se usa EnvironmentFile',
    '${SUDO} sed -i "/^$/N;/^\\n$/D" "${SERVICE_FILE}"',
    '${SUDO} systemctl daemon-reload',
    '${SUDO} systemctl enable "${SERVICE_NAME}"',
    '',
    'echo "[6/6] Arranque del servicio..."',
    'if [[ "${SERVER_NUMBER}" =~ ^53[0-9]{8}$ ]]; then',
    '  ${SUDO} systemctl restart "${SERVICE_NAME}"',
    '  echo "Listo: ${SERVICE_NAME} está activo."',
    '  echo "Revisa conexión con: sudo journalctl -u ${SERVICE_NAME} -f"',
    '  if [[ "${ASSUME_YES}" -eq 0 ]] && ask_yes_no "¿Quieres ver los logs en vivo ahora?" 1; then',
    '    ${SUDO} journalctl -u "${SERVICE_NAME}" -f',
    '  fi',
    'else',
    '  echo "Servicio instalado pero NO iniciado porque falta un número real."',
    '  if [[ "${USE_ENV_FILE}" -eq 1 ]]; then',
    '    echo "Edita ${ENV_FILE} y luego ejecuta: sudo systemctl start ${SERVICE_NAME}"',
    '  else',
    '    echo "Edita ${SERVICE_FILE} y luego ejecuta: sudo systemctl daemon-reload && sudo systemctl start ${SERVICE_NAME}"',
    '  fi',
    'fi',
    '',
  ];

  return lines.join('\n');
}

export function generateUploadCommands(config: DeployConfig) {
  const user = config.linuxUser.trim() || 'ubuntu';
  const host = config.sshHost.trim() || 'IP_DE_TU_VPS';
  const port = Math.max(1, Math.round(config.sshPort || 22));
  const installDir = resolveInstallDir(config);
  const localFolder = config.localFolderName.trim() || 'Tofu-vpn';
  const repoUrl = `https://github.com/${config.githubUser.trim() || 'TU_USUARIO'}/${config.githubRepo.trim() || 'rtcvpn-server'}.git`;
  const branch = config.githubBranch.trim() || 'main';
  const sshPortFlag = port !== 22 ? `-p ${port} ` : '';
  const scpPortFlag = port !== 22 ? `-P ${port} ` : '';

  return {
    sshConnect: `ssh ${sshPortFlag}${user}@${host}`,
    gitClone: `git clone --branch ${branch} ${repoUrl} ${shQuote(installDir)} && cd ${shQuote(installDir)}`,
    scpUpload: `scp ${scpPortFlag}-r ${shQuote(localFolder)} ${user}@${host}:${shQuote(installDir)}`,
    manualVenv: [
      `cd ${shQuote(installDir)}`,
      'python3 -m venv .venv',
      'source .venv/bin/activate',
      'pip install --upgrade pip',
      'pip install -r requirements.txt',
    ].join('\n'),
    quickForegroundTest: [
      `cd ${shQuote(installDir)}`,
      `./.venv/bin/python ${config.entryScript.trim() || 'rtcvpn_server.py'} ${config.serverNumber.trim() || '53XXXXXXXX'}`,
    ].join('\n'),
  };
}

export function generateNetworkCheckScript(config: DeployConfig): string {
  const endpointBlocks = config.endpoints.map((ep) => {
    const safeLabel = ep.label.replace(/"/g, "'");
    const host = ep.host.trim();
    const port = ep.port;
    const isStunCandidate = port === 3478 || ep.id === 'turn';
    const blocks: string[] = [];

    if (ep.protocol === 'TCP' || ep.protocol === 'UDP/TCP') {
      blocks.push(
        `test_tcp "${safeLabel}" ${shQuote(host)} ${port}`,
      );
    }

    if (ep.protocol === 'UDP' || ep.protocol === 'UDP/TCP') {
      if (isStunCandidate) {
        blocks.push(`test_stun_udp "${safeLabel}" ${shQuote(host)} ${port}`);
      } else {
        blocks.push(`test_udp_reachability "${safeLabel}" ${shQuote(host)} ${port}`);
      }
    }

    return blocks.join('\n');
  });

  return [
    '#!/usr/bin/env bash',
    'set -euo pipefail',
    '',
    '# Verificación de conectividad saliente para rtcvpn-server',
    '# No requiere abrir puertos entrantes en el VPS.',
    '# Ejecuta con: bash check_network.sh',
    '',
    'PASS_COUNT=0',
    'FAIL_COUNT=0',
    '',
    'test_tcp() {',
    '  local label="$1" host="$2" port="$3"',
    '  if python3 - "$host" "$port" <<\'PY\'',
    'import socket, sys',
    'host, port = sys.argv[1], int(sys.argv[2])',
    'try:',
    '    with socket.create_connection((host, port), timeout=5):',
    '        sys.exit(0)',
    'except OSError as exc:',
    '    print(f"    detalle: {exc}", file=sys.stderr)',
    '    sys.exit(1)',
    'PY',
    '  then',
    '    echo "[OK]    TCP  ${host}:${port}  (${label})"',
    '    PASS_COUNT=$((PASS_COUNT + 1))',
    '  else',
    '    echo "[FALLO] TCP  ${host}:${port}  (${label})"',
    '    FAIL_COUNT=$((FAIL_COUNT + 1))',
    '  fi',
    '}',
    '',
    'test_stun_udp() {',
    '  local label="$1" host="$2" port="$3"',
    '  # Envía un STUN Binding Request (RFC 5389) real por UDP para confirmar respuesta TURN/STUN.',
    '  if python3 - "$host" "$port" <<\'PY\'',
    'import os, socket, struct, sys',
    'host, port = sys.argv[1], int(sys.argv[2])',
    'tx_id = os.urandom(12)',
    'packet = struct.pack("!HHI", 0x0001, 0, 0x2112A442) + tx_id',
    'sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)',
    'sock.settimeout(4)',
    'try:',
    '    sock.sendto(packet, (host, port))',
    '    data, _ = sock.recvfrom(2048)',
    '    if len(data) >= 20 and data[8:20] == tx_id:',
    '        sys.exit(0)',
    '    print(f"    detalle: respuesta inesperada ({len(data)} bytes)", file=sys.stderr)',
    '    sys.exit(1)',
    'except OSError as exc:',
    '    print(f"    detalle: {exc}", file=sys.stderr)',
    '    sys.exit(1)',
    'finally:',
    '    sock.close()',
    'PY',
    '  then',
    '    echo "[OK]    UDP  ${host}:${port}  (${label} respondió STUN)"',
    '    PASS_COUNT=$((PASS_COUNT + 1))',
    '  else',
    '    echo "[FALLO] UDP  ${host}:${port}  (${label} sin respuesta STUN o bloqueado)"',
    '    FAIL_COUNT=$((FAIL_COUNT + 1))',
    '  fi',
    '}',
    '',
    'test_udp_reachability() {',
    '  local label="$1" host="$2" port="$3"',
    '  if python3 - "$host" "$port" <<\'PY\'',
    'import socket, sys',
    'host, port = sys.argv[1], int(sys.argv[2])',
    'sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)',
    'sock.settimeout(3)',
    'try:',
    '    sock.connect((host, port))',
    '    sock.send(b"\\x00")',
    '    sys.exit(0)',
    'except OSError as exc:',
    '    print(f"    detalle: {exc}", file=sys.stderr)',
    '    sys.exit(1)',
    'finally:',
    '    sock.close()',
    'PY',
    '  then',
    '    echo "[AVISO] UDP  ${host}:${port}  (${label}: ruta abierta; no confirma respuesta del servicio)"',
    '    PASS_COUNT=$((PASS_COUNT + 1))',
    '  else',
    '    echo "[FALLO] UDP  ${host}:${port}  (${label})"',
    '    FAIL_COUNT=$((FAIL_COUNT + 1))',
    '  fi',
    '}',
    '',
    'echo "Iniciando diagnóstico saliente desde $(hostname)..."',
    'echo "------------------------------------------------"',
    ...endpointBlocks,
    'echo "------------------------------------------------"',
    'echo "Resumen: ${PASS_COUNT} OK / ${FAIL_COUNT} fallos"',
    'if [[ "${FAIL_COUNT}" -gt 0 ]]; then',
    '  echo "Revisa el firewall saliente de tu proveedor VPS o si el puerto UDP 3478 está bloqueado."',
    '  exit 1',
    'fi',
    '',
  ].join('\n');
}

export function generateDockerfile(config: DeployConfig): string {
  const script = config.entryScript.trim() || 'rtcvpn_server.py';
  return [
    `FROM python:${config.dockerPythonVersion}`,
    '',
    'ENV PYTHONDONTWRITEBYTECODE=1 \\',
    '    PYTHONUNBUFFERED=1',
    '',
    'WORKDIR /app',
    '',
    'COPY requirements.txt .',
    'RUN pip install --no-cache-dir -r requirements.txt',
    '',
    'COPY . .',
    '',
    '# Ejecutar como usuario sin privilegios',
    'RUN useradd --create-home --shell /bin/false rtcvpn && chown -R rtcvpn:rtcvpn /app',
    'USER rtcvpn',
    '',
    '# No se requieren puertos entrantes; solo tráfico saliente TCP/UDP.',
    `ENTRYPOINT ["python", "${script}"]`,
    '',
  ].join('\n');
}

export function generateDockerCompose(config: DeployConfig): string {
  const image = `${config.dockerImageName.trim() || 'rtcvpn-server'}:${config.dockerImageTag.trim() || '1.0.0'}`;
  const container = config.dockerContainerName.trim() || 'rtcvpn-server';
  const service = config.serviceName.trim() || 'rtcvpn';

  const lines: string[] = [
    'services:',
    `  ${service}:`,
    '    build: .',
    `    image: ${image}`,
    `    container_name: ${container}`,
    `    restart: ${config.dockerRestartPolicy}`,
  ];

  if (config.dockerNetworkMode === 'host') {
    lines.push('    network_mode: host');
  }

  lines.push(
    '    env_file:',
    '      - .env',
    '    command: ["${RTCVPN_SERVER_NUMBER:?Define RTCVPN_SERVER_NUMBER en .env}"]',
    '    logging:',
    '      driver: json-file',
    '      options:',
    '        max-size: "10m"',
    '        max-file: "3"',
    '',
  );

  return lines.join('\n');
}

export function generateDockerIgnore(): string {
  return [
    '__pycache__/',
    '*.py[cod]',
    '.venv/',
    'venv/',
    '.env',
    '.git/',
    '.gitignore',
    'README.md',
    'LICENSE',
    '*.log',
    '.DS_Store',
    '',
  ].join('\n');
}

export function generateDockerCommands(config: DeployConfig) {
  const service = config.serviceName.trim() || 'rtcvpn';
  const num = config.serverNumber.trim() || '53XXXXXXXX';
  return {
    createEnv: `printf 'RTCVPN_SERVER_NUMBER=${num}\\n' > .env && chmod 600 .env`,
    up: 'docker compose up -d --build',
    logs: `docker compose logs -f ${service}`,
    restart: `docker compose restart ${service}`,
    down: 'docker compose down',
  };
}

export function generateGitignore(): string {
  return [
    '__pycache__/',
    '*.py[cod]',
    '*$py.class',
    '.venv/',
    'venv/',
    'env/',
    '.env',
    '*.env',
    '*.log',
    '.DS_Store',
    'Thumbs.db',
    '.idea/',
    '.vscode/',
    '',
  ].join('\n');
}

export function generateMitLicense(config: DeployConfig): string {
  const year = Number.isFinite(config.licenseYear) ? config.licenseYear : new Date().getFullYear();
  const holder = config.licenseHolder.trim() || 'Tu Nombre o Alias';
  return [
    'MIT License',
    '',
    `Copyright (c) ${year} ${holder}`,
    '',
    'Permission is hereby granted, free of charge, to any person obtaining a copy',
    'of this software and associated documentation files (the "Software"), to deal',
    'in the Software without restriction, including without limitation the rights',
    'to use, copy, modify, merge, publish, distribute, sublicense, and/or sell',
    'copies of the Software, and to permit persons to whom the Software is',
    'furnished to do so, subject to the following conditions:',
    '',
    'The above copyright notice and this permission notice shall be included in all',
    'copies or substantial portions of the Software.',
    '',
    'THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR',
    'IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,',
    'FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE',
    'AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER',
    'LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,',
    'OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE',
    'SOFTWARE.',
    '',
  ].join('\n');
}

export function generateReadme(config: DeployConfig): string {
  const user = config.githubUser.trim() || 'TU_USUARIO';
  const repo = config.githubRepo.trim() || 'rtcvpn-server';
  const branch = config.githubBranch.trim() || 'main';
  const tag = config.releaseTag.trim() || 'v1.0.0';
  const service = config.serviceName.trim() || 'rtcvpn';
  const script = config.entryScript.trim() || 'rtcvpn_server.py';
  const installDir = resolveInstallDir(config);
  const envFile = resolveEnvFilePath(config);

  const endpointRows = config.endpoints
    .map((ep) => `| ${ep.label} | \`${ep.host}:${ep.port}\` | ${ep.protocol} saliente | ${ep.purpose} |`)
    .join('\n');

  const lines: string[] = [
    `# ${repo}`,
    '',
    'Servidor RTC VPN (`rtcvpn_server.py`) para toDus VPN.',
    '',
    '## Requisitos',
    '',
    `- Python ${config.pythonMinVersion} o superior.`,
    '- VPS con Linux (Ubuntu o Debian recomendado) que permita tráfico saliente TCP y UDP.',
    '- No es necesario abrir puertos entrantes en el firewall.',
    '',
    '### Destinos de red salientes',
    '',
    '| Servicio | Destino | Protocolo | Uso |',
    '| :--- | :--- | :--- | :--- |',
    endpointRows,
    '',
    '## Instalación',
    '',
    '### Opción 1: Clonar desde GitHub',
    '',
    '```bash',
    `git clone --branch ${branch} https://github.com/${user}/${repo}.git`,
    `cd ${repo}`,
    'python3 -m venv .venv',
    'source .venv/bin/activate',
    'pip install --upgrade pip',
    'pip install -r requirements.txt',
    '```',
  ];

  if (config.includeZipInReadme) {
    lines.push(
      '',
      '### Opción 2: Descargar el release',
      '',
      `Descarga el archivo \`.zip\` desde la sección de Releases (\`${tag}\`) y descomprímelo:`,
      '',
      '```bash',
      `unzip ${repo}.zip`,
      `cd ${repo}`,
      '```',
    );
  }

  lines.push(
    '',
    '## Ejecución manual de prueba',
    '',
    '```bash',
    `./.venv/bin/python ${script} 53XXXXXXXX`,
    '```',
    '',
    'Cuando conecte correctamente verás un mensaje similar a:',
    '',
    '```text',
    '[xmpp] conectado como 53XXXXXXXX@im.todus.cu/..._Server',
    '```',
    '',
    '## Despliegue 24/7 con systemd',
    '',
    'Puedes usar el instalador incluido (`install.sh`) o copiar el archivo de servicio:',
    '',
    '```bash',
    `sudo cp ${service}.service /etc/systemd/system/${service}.service`,
  );

  if (config.useEnvironmentFile) {
    lines.push(
      `sudo mkdir -p /etc/${service}`,
      `sudo cp ${service}.env ${envFile}`,
      `sudo chmod 640 ${envFile}`,
    );
  }

  lines.push(
    'sudo systemctl daemon-reload',
    `sudo systemctl enable --now ${service}`,
    `sudo journalctl -u ${service} -f`,
    '```',
  );

  if (config.includeDockerInReadme) {
    lines.push(
      '',
      '## Despliegue con Docker Compose',
      '',
      '```bash',
      "printf 'RTCVPN_SERVER_NUMBER=53XXXXXXXX\\n' > .env && chmod 600 .env",
      'docker compose up -d --build',
      `docker compose logs -f ${service}`,
      '```',
    );
  }

  lines.push(
    '',
    '## Diagnóstico de red y TURN',
    '',
    'Si el VPS no logra conectar o las llamadas fallan al establecer tráfico UDP, ejecuta:',
    '',
    '```bash',
    'bash check_network.sh',
    '```',
    '',
    '## Seguridad',
    '',
    '- No subas tu archivo `.env`, tokens ni tu número real al repositorio público.',
    `- Ruta de instalación de referencia: \`${installDir}\`.`,
    '',
    '## Licencia',
    '',
    `Este proyecto se distribuye bajo la licencia MIT (${config.licenseYear} ${config.licenseHolder.trim() || 'Autor'}). Consulta \`LICENSE\` para más detalles.`,
    '',
  );

  return lines.join('\n');
}

export function generateGithubCommands(config: DeployConfig) {
  const user = config.githubUser.trim() || 'TU_USUARIO';
  const repo = config.githubRepo.trim() || 'rtcvpn-server';
  const branch = config.githubBranch.trim() || 'main';
  const tag = config.releaseTag.trim() || 'v1.0.0';
  const remoteUrl = `https://github.com/${user}/${repo}.git`;

  return {
    initPush: [
      'git init',
      'git add .',
      `git commit -m "Initial commit: ${repo}"`,
      `git branch -M ${branch}`,
      `git remote add origin ${remoteUrl}`,
      `git push -u origin ${branch}`,
    ].join('\n'),
    ghCli: [
      'git init',
      'git add .',
      `git commit -m "Initial commit: ${repo}"`,
      `gh repo create ${repo} --public --source=. --remote=origin --push`,
    ].join('\n'),
    releaseNotes: [
      `git tag -a ${tag} -m "Release ${tag}"`,
      `git push origin ${tag}`,
    ].join('\n'),
  };
}

export function generateAllArtifacts(config: DeployConfig): GeneratedArtifact[] {
  const service = config.serviceName.trim() || 'rtcvpn';
  const artifacts: GeneratedArtifact[] = [
    {
      id: 'systemd-service',
      filename: `${service}.service`,
      zipPath: `vps/${service}.service`,
      language: 'ini',
      content: generateSystemdService(config),
      description: 'Unidad systemd para mantener el servidor activo 24/7.',
    },
  ];

  if (config.useEnvironmentFile) {
    artifacts.push({
      id: 'systemd-env',
      filename: `${service}.env`,
      zipPath: `vps/${service}.env`,
      language: 'bash',
      content: generateEnvFile(config),
      description: 'Archivo de entorno para aislar el número de servidor (chmod 640/600).',
    });
  }

  artifacts.push(
    {
      id: 'install-sh',
      filename: 'install.sh',
      zipPath: 'vps/install.sh',
      language: 'bash',
      content: generateInstallScript(config),
      description: 'Instalador idempotente para Ubuntu/Debian.',
      executable: true,
    },
    {
      id: 'check-network-sh',
      filename: 'check_network.sh',
      zipPath: 'vps/check_network.sh',
      language: 'bash',
      content: generateNetworkCheckScript(config),
      description: 'Diagnóstico saliente TCP y sonda STUN/UDP para TURN.',
      executable: true,
    },
    {
      id: 'dockerfile',
      filename: 'Dockerfile',
      zipPath: 'docker/Dockerfile',
      language: 'dockerfile',
      content: generateDockerfile(config),
      description: 'Imagen Python ligera ejecutada con usuario sin privilegios.',
    },
    {
      id: 'docker-compose',
      filename: 'docker-compose.yml',
      zipPath: 'docker/docker-compose.yml',
      language: 'yaml',
      content: generateDockerCompose(config),
      description: 'Orquestación Docker Compose con rotación de logs.',
    },
    {
      id: 'dockerignore',
      filename: '.dockerignore',
      zipPath: 'docker/.dockerignore',
      language: 'text',
      content: generateDockerIgnore(),
      description: 'Exclusiones al construir la imagen Docker.',
    },
    {
      id: 'gitignore',
      filename: '.gitignore',
      zipPath: 'github/.gitignore',
      language: 'text',
      content: generateGitignore(),
      description: 'Evita subir __pycache__, entornos virtuales, .env y logs.',
    },
    {
      id: 'license',
      filename: 'LICENSE',
      zipPath: 'github/LICENSE',
      language: 'text',
      content: generateMitLicense(config),
      description: 'Licencia MIT lista para repositorio público.',
    },
    {
      id: 'readme',
      filename: 'README.md',
      zipPath: 'github/README.md',
      language: 'markdown',
      content: generateReadme(config),
      description: 'Documentación en español con instalación, systemd, Docker y red.',
    },
  );

  return artifacts;
}

export function generateQuickGuideText(config: DeployConfig): string {
  const service = config.serviceName.trim() || 'rtcvpn';
  const installDir = resolveInstallDir(config);
  return [
    `Paquete de despliegue generado para ${config.githubRepo || 'rtcvpn-server'}`,
    '================================================================',
    '',
    'Contenido del archivo ZIP:',
    `- vps/${service}.service       Unidad systemd`,
    ...(config.useEnvironmentFile
      ? [`- vps/${service}.env           Archivo de entorno (reemplaza el número real)`]
      : []),
    '- vps/install.sh               Instalador para Ubuntu/Debian',
    '- vps/check_network.sh         Verificación de red saliente y TURN (UDP/TCP)',
    '- docker/Dockerfile            Imagen Docker sin privilegios',
    '- docker/docker-compose.yml    Configuración Docker Compose',
    '- docker/.dockerignore         Exclusiones de build Docker',
    '- github/.gitignore            Exclusiones Git',
    '- github/LICENSE               Licencia MIT',
    '- github/README.md             README actualizado',
    '',
    'Pasos rápidos:',
    '1. Copia github/.gitignore, github/LICENSE y github/README.md a tu proyecto y súbelo a GitHub.',
    `2. En el VPS, verifica conectividad saliente: bash check_network.sh`,
    `3. Ejecuta el instalador: bash install.sh (ruta configurada: ${installDir}).`,
    `4. Revisa los logs: sudo journalctl -u ${service} -f`,
    '',
    'Seguridad: no subas archivos .env ni números reales a repositorios públicos.',
    '',
  ].join('\n');
}
