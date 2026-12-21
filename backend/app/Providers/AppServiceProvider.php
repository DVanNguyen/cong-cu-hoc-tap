<?php

namespace App\Providers;

use Illuminate\Foundation\Console\ServeCommand;
use Illuminate\Support\ServiceProvider;

class AppServiceProvider extends ServiceProvider
{
    /**
     * Register any application services.
     */
    public function register(): void
    {
        foreach ([
            'SystemRoot', 'SYSTEMROOT', 'WINDIR', 'windir',
            'COMSPEC', 'ComSpec', 'TEMP', 'TMP',
            'USERPROFILE', 'LOCALAPPDATA', 'APPDATA',
        ] as $envVar) {
            if (!in_array($envVar, ServeCommand::$passthroughVariables, true)) {
                ServeCommand::$passthroughVariables[] = $envVar;
            }
        }

        $this->app->extend(ServeCommand::class, function ($command, $app) {
            return new class($app['files']) extends ServeCommand {
                private bool $usingApache = false;

                protected function serverCommand()
                {
                    $httpd = 'C:/XAMPP/apache/bin/httpd.exe';
                    $phpMod = 'C:/XAMPP/php/php8apache2_4.dll';
                    if (is_file($httpd) && is_file($phpMod)) {
                        $host = (string) $this->host();
                        $port = (string) $this->port();
                        $publicDir = str_replace('\\', '/', public_path());
                        $storageDir = str_replace('\\', '/', storage_path());
                        $fwDir = "{$storageDir}/framework";
                        $logDir = "{$storageDir}/logs";
                        if (!is_dir($fwDir)) {
                            @mkdir($fwDir, 0775, true);
                        }
                        if (!is_dir($logDir)) {
                            @mkdir($logDir, 0775, true);
                        }
                        $confPath = "{$fwDir}/apache-serve-{$port}.conf";
                        $pidFile = "{$fwDir}/apache-serve-{$port}.pid";
                        $errorLog = "{$logDir}/apache-error.log";
                        $accessLog = "{$logDir}/apache-access.log";

                        $conf = <<<APACHE
ServerRoot "C:/XAMPP/apache"
PidFile "{$pidFile}"
Listen {$host}:{$port}
ServerName localhost:{$port}

LoadModule access_compat_module modules/mod_access_compat.so
LoadModule authz_core_module modules/mod_authz_core.so
LoadModule authz_host_module modules/mod_authz_host.so
LoadModule dir_module modules/mod_dir.so
LoadModule env_module modules/mod_env.so
LoadModule headers_module modules/mod_headers.so
LoadModule log_config_module modules/mod_log_config.so
LoadModule mime_module modules/mod_mime.so
LoadModule negotiation_module modules/mod_negotiation.so
LoadModule rewrite_module modules/mod_rewrite.so
LoadModule setenvif_module modules/mod_setenvif.so

SetEnv MIBDIRS "C:/XAMPP/php/extras/mibs"
SetEnv PHP_PEAR_SYSCONF_DIR "\\xampp\\php"
SetEnv PHPRC "\\xampp\\php"
LoadFile "C:/XAMPP/php/php8ts.dll"
LoadFile "C:/XAMPP/php/libpq.dll"
LoadFile "C:/XAMPP/php/libsqlite3.dll"
LoadModule php_module "C:/XAMPP/php/php8apache2_4.dll"
PHPINIDir "C:/XAMPP/php"

<IfModule mpm_winnt_module>
    ThreadsPerChild 32
    MaxConnectionsPerChild 0
</IfModule>

TypesConfig conf/mime.types
DirectoryIndex index.php index.html
Timeout 900
LimitRequestBody 545259520

DocumentRoot "{$publicDir}"
<Directory "{$publicDir}">
    Options Indexes FollowSymLinks
    AllowOverride All
    Require all granted
    php_admin_value upload_max_filesize 512M
    php_admin_value post_max_size 520M
    php_admin_value memory_limit 1024M
    php_admin_value max_execution_time 600
    php_admin_value max_input_time 600
</Directory>

<FilesMatch "\.php$">
    SetHandler application/x-httpd-php
</FilesMatch>

LogFormat "%h %l %u %t \"%r\" %>s %b" common
ErrorLog "{$errorLog}"
CustomLog "{$accessLog}" common
APACHE;
                        file_put_contents($confPath, $conf . "\n");
                        $this->usingApache = true;
                        $this->components->info("Server running on [http://{$host}:{$port}] (Apache High-Speed Engine).");
                        return [$httpd, '-DFOREGROUND', '-f', $confPath];
                    }

                    $cmd = parent::serverCommand();
                    $iniFlags = [
                        '-d', 'upload_max_filesize=512M',
                        '-d', 'post_max_size=520M',
                        '-d', 'memory_limit=1024M',
                        '-d', 'max_execution_time=600',
                        '-d', 'max_input_time=600',
                    ];
                    $sIndex = array_search('-S', $cmd, true);
                    if ($sIndex !== false) {
                        array_splice($cmd, $sIndex, 0, $iniFlags);
                    } else {
                        $binary = array_shift($cmd);
                        $cmd = array_merge([$binary], $iniFlags, $cmd);
                    }
                    return $cmd;
                }

                protected function handleProcessOutput()
                {
                    if (!$this->usingApache) {
                        return parent::handleProcessOutput();
                    }
                    return function ($type, $buffer) {
                        $lines = preg_split("/\r\n|\n|\r/", (string) $buffer);
                        foreach ($lines ?: [] as $ln) {
                            $trimmed = trim($ln);
                            if ($trimmed !== '') {
                                $this->line($trimmed);
                            }
                        }
                    };
                }
            };
        });
    }

    /**
     * Bootstrap any application services.
     */
    public function boot(): void
    {
        //
    }
}
