<?php

namespace App\Models;

use Illuminate\Database\Eloquent\Factories\HasFactory;
use Illuminate\Database\Eloquent\Model;
use Illuminate\Database\Eloquent\Relations\HasMany;

class Course extends Model
{
    use HasFactory;

    protected $fillable = [
        'code',
        'name',
        'lecturer',
        'description',
    ];

    public function lectures(): HasMany
    {
        return $this->hasMany(Lecture::class)->orderBy('id', 'asc');
    }
}
