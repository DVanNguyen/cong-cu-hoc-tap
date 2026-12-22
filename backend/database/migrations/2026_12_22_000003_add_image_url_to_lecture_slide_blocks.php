<?php

use Illuminate\Database\Migrations\Migration;
use Illuminate\Database\Schema\Blueprint;
use Illuminate\Support\Facades\Schema;

return new class extends Migration
{
    public function up(): void
    {
        if (Schema::hasTable('lecture_slide_blocks') && !Schema::hasColumn('lecture_slide_blocks', 'image_url')) {
            Schema::table('lecture_slide_blocks', function (Blueprint $table) {
                $table->string('image_url', 500)->nullable()->after('original_slide_text');
            });
        }
    }

    public function down(): void
    {
        if (Schema::hasTable('lecture_slide_blocks') && Schema::hasColumn('lecture_slide_blocks', 'image_url')) {
            Schema::table('lecture_slide_blocks', function (Blueprint $table) {
                $table->dropColumn('image_url');
            });
        }
    }
};
